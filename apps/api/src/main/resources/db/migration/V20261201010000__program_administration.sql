-- A template is an immutable independent snapshot. Validate provenance on INSERT,
-- while allowing its original program to be deleted without changing the catalog.
ALTER TABLE rti.program_templates DROP CONSTRAINT fk_program_templates_source_program;
ALTER TABLE rti.questionnaire_templates DROP CONSTRAINT fk_questionnaire_templates_source_program;
CREATE FUNCTION rti.check_template_program_origin() RETURNS trigger LANGUAGE plpgsql
SET search_path=pg_catalog AS $$
BEGIN
    PERFORM 1 FROM rti.programs WHERE organization_id=NEW.source_organization_id AND id=NEW.source_program_id FOR KEY SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Template source program is unavailable' USING ERRCODE='23503'; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER program_template_origin BEFORE INSERT ON rti.program_templates
    FOR EACH ROW EXECUTE FUNCTION rti.check_template_program_origin();
CREATE TRIGGER questionnaire_template_origin BEFORE INSERT ON rti.questionnaire_templates
    FOR EACH ROW EXECUTE FUNCTION rti.check_template_program_origin();
REVOKE ALL ON FUNCTION rti.check_template_program_origin() FROM PUBLIC;

CREATE TABLE rti.program_deletions (
    organization_id UUID NOT NULL REFERENCES rti.organizations(id),
    program_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES rti.users(id),
    deleted_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(organization_id,program_id)
);
ALTER TABLE rti.program_deletions ENABLE ROW LEVEL SECURITY;
CREATE POLICY program_deletions_tenant ON rti.program_deletions FOR SELECT TO rti_app
    USING(organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID);
GRANT SELECT ON rti.program_deletions TO rti_app;

CREATE FUNCTION rti.program_owned_invitation_ids(p_org UUID,p_program UUID) RETURNS UUID[]
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
    WITH candidates AS (
        SELECT invitation_id id FROM rti.enrollments WHERE organization_id=p_org AND program_id=p_program
        UNION SELECT invitation_id FROM rti.enrollment_changes WHERE organization_id=p_org AND program_id=p_program
        UNION SELECT previous_invitation_id FROM rti.enrollment_changes WHERE organization_id=p_org AND program_id=p_program
    )
    SELECT coalesce(array_agg(id ORDER BY id),'{}'::UUID[]) FROM candidates c WHERE id IS NOT NULL
    AND NOT EXISTS(SELECT FROM rti.enrollments e WHERE e.organization_id=p_org AND e.program_id<>p_program AND e.invitation_id=c.id)
    AND NOT EXISTS(SELECT FROM rti.enrollment_changes e WHERE e.organization_id=p_org AND e.program_id<>p_program
        AND (e.invitation_id=c.id OR e.previous_invitation_id=c.id));
$$;
REVOKE ALL ON FUNCTION rti.program_owned_invitation_ids(UUID,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION rti.program_owned_invitation_ids(UUID,UUID) TO rti_app;

CREATE FUNCTION rti.program_deletion_counts(p_org UUID,p_program UUID) RETURNS JSONB
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
    SELECT jsonb_build_object(
        'dimensions',(SELECT count(*) FROM rti.program_modules WHERE organization_id=p_org AND program_id=p_program),
        'sessions',(SELECT count(*) FROM rti.program_sessions WHERE organization_id=p_org AND program_id=p_program),
        'activities',(SELECT count(*) FROM rti.program_activities WHERE organization_id=p_org AND program_id=p_program),
        'participants',(SELECT count(*) FROM rti.enrollments WHERE organization_id=p_org AND program_id=p_program),
        'forms',(SELECT count(*) FROM rti.activity_evaluations WHERE organization_id=p_org AND program_id=p_program),
        'submissions',(SELECT count(*) FROM rti.activity_evaluation_responses WHERE organization_id=p_org AND program_id=p_program),
        'answers',(SELECT count(*) FROM rti.activity_evaluation_answers WHERE organization_id=p_org AND program_id=p_program),
        'files',(SELECT count(*) FROM rti.participant_files WHERE organization_id=p_org AND program_id=p_program),
        'images',(SELECT count(*) FROM rti.activity_answer_images WHERE organization_id=p_org AND program_id=p_program),
        'discProfiles',(SELECT count(*) FROM rti.program_participant_disc_profiles WHERE organization_id=p_org AND program_id=p_program),
        'schedules',(SELECT count(*) FROM rti.session_schedules WHERE organization_id=p_org AND program_id=p_program),
        'invitations',cardinality(rti.program_owned_invitation_ids(p_org,p_program)),
        'notices',(SELECT count(*) FROM rti.activity_notifications WHERE organization_id=p_org AND program_id=p_program)
          +(SELECT count(*) FROM rti.session_schedule_notifications n JOIN rti.session_schedule_history h ON h.organization_id=n.organization_id AND h.id=n.revision_id WHERE h.organization_id=p_org AND h.program_id=p_program),
        'history',(SELECT count(*) FROM rti.enrollment_changes WHERE organization_id=p_org AND program_id=p_program)
          +(SELECT count(*) FROM rti.session_schedule_history WHERE organization_id=p_org AND program_id=p_program)
          +(SELECT count(*) FROM rti.program_participant_disc_profile_revisions WHERE organization_id=p_org AND program_id=p_program)
          +(SELECT count(*) FROM rti.activity_form_response_revisions WHERE organization_id=p_org AND program_id=p_program)
          +(SELECT count(*) FROM rti.activity_reminder_deliveries WHERE organization_id=p_org AND program_id=p_program)
          +(SELECT count(*) FROM rti.session_closure_acknowledgements WHERE organization_id=p_org AND program_id=p_program)
    );
$$;
REVOKE ALL ON FUNCTION rti.program_deletion_counts(UUID,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION rti.program_deletion_counts(UUID,UUID) TO rti_app;

-- The runtime cannot delete immutable histories directly. The single scoped
-- operation owns that privilege, checks tenant/actor/confirmation, and is atomic.
CREATE FUNCTION rti.delete_program(p_org UUID,p_program UUID,p_actor UUID,p_version BIGINT,p_name TEXT,p_counts JSONB)
RETURNS TEXT LANGUAGE plpgsql SECURITY DEFINER SET search_path=pg_catalog AS $$
DECLARE item rti.programs%ROWTYPE; invitation_ids UUID[]; child TEXT;
BEGIN
    IF p_org IS DISTINCT FROM NULLIF(current_setting('app.current_organization_id',true),'')::UUID
       OR NOT EXISTS(SELECT FROM rti.organization_memberships m JOIN rti.users u ON u.id=m.user_id
           JOIN rti.membership_roles r ON r.membership_id=m.id WHERE m.organization_id=p_org
           AND m.user_id=p_actor AND m.status='ACTIVE' AND u.status='ACTIVE' AND r.role='CONSULTANT') THEN RETURN 'DENIED'; END IF;
    SELECT * INTO item FROM rti.programs WHERE organization_id=p_org AND id=p_program FOR UPDATE;
    IF NOT FOUND THEN RETURN 'NOT_FOUND'; END IF;
    IF item.version IS DISTINCT FROM p_version THEN RETURN 'VERSION_CONFLICT'; END IF;
    IF p_name IS DISTINCT FROM item.name THEN RETURN 'CONFIRMATION_MISMATCH'; END IF;
    IF p_counts IS DISTINCT FROM rti.program_deletion_counts(p_org,p_program) THEN RETURN 'PREVIEW_CHANGED'; END IF;
    invitation_ids:=rti.program_owned_invitation_ids(p_org,p_program);
    -- Serialize with invitations already claimed by another request. No cooldown.
    PERFORM id FROM rti.user_invitations WHERE organization_id=p_org AND id=ANY(invitation_ids) ORDER BY id FOR UPDATE;
    IF EXISTS(SELECT FROM rti.user_invitations WHERE organization_id=p_org AND id=ANY(invitation_ids)
          AND delivery_status='SENDING' AND delivery_lease_until>clock_timestamp())
       OR EXISTS(SELECT FROM rti.activity_reminder_deliveries WHERE organization_id=p_org AND program_id=p_program
          AND status='REQUESTED' AND requested_at>clock_timestamp()-interval '2 minutes') THEN RETURN 'DELIVERY_IN_PROGRESS'; END IF;
    DELETE FROM rti.session_schedule_notifications n USING rti.session_schedule_history h
        WHERE n.organization_id=h.organization_id AND n.revision_id=h.id AND h.organization_id=p_org AND h.program_id=p_program;
    FOREACH child IN ARRAY ARRAY[
        'activity_notifications','activity_answer_images','activity_evaluation_answers','activity_form_response_revisions',
        'activity_evaluation_responses','activity_evaluation_questions','activity_evaluations','session_closure_acknowledgements',
        'session_schedule_history','session_schedules','activity_reminder_deliveries','program_participant_disc_profile_revisions',
        'program_participant_disc_profiles','participant_files','activity_assignments','enrollment_changes','enrollments',
        'program_activities','program_sessions','program_modules']
    LOOP
        EXECUTE format('DELETE FROM rti.%I WHERE organization_id=$1 AND program_id=$2',child) USING p_org,p_program;
    END LOOP;
    DELETE FROM rti.user_invitations WHERE organization_id=p_org AND id=ANY(invitation_ids);
    DELETE FROM rti.programs WHERE organization_id=p_org AND id=p_program;
    INSERT INTO rti.program_deletions(organization_id,program_id,actor_id) VALUES(p_org,p_program,p_actor);
    RETURN 'DELETED';
END $$;
REVOKE ALL ON FUNCTION rti.delete_program(UUID,UUID,UUID,BIGINT,TEXT,JSONB) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION rti.delete_program(UUID,UUID,UUID,BIGINT,TEXT,JSONB) TO rti_app;

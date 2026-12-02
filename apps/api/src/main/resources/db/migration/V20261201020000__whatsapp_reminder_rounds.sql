CREATE TABLE rti.whatsapp_reminder_rounds (
    id UUID PRIMARY KEY DEFAULT uuidv7(), organization_id UUID NOT NULL, program_id UUID NOT NULL,
    command_id UUID NOT NULL, round_number INTEGER NOT NULL CHECK(round_number>0),
    created_by UUID NOT NULL REFERENCES rti.users(id), actor_label TEXT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(organization_id,program_id,id), UNIQUE(organization_id,program_id,command_id),
    UNIQUE(organization_id,program_id,round_number),
    FOREIGN KEY(organization_id,program_id) REFERENCES rti.programs(organization_id,id)
);
CREATE TABLE rti.whatsapp_reminder_recipients (
    organization_id UUID NOT NULL, program_id UUID NOT NULL, round_id UUID NOT NULL, enrollment_id UUID NOT NULL,
    participant_name TEXT NOT NULL, sent BOOLEAN NOT NULL DEFAULT false, version BIGINT NOT NULL DEFAULT 0,
    updated_at TIMESTAMPTZ, updated_by UUID REFERENCES rti.users(id), actor_label TEXT,
    PRIMARY KEY(organization_id,program_id,round_id,enrollment_id),
    FOREIGN KEY(organization_id,program_id,round_id) REFERENCES rti.whatsapp_reminder_rounds(organization_id,program_id,id),
    FOREIGN KEY(organization_id,program_id,enrollment_id) REFERENCES rti.enrollments(organization_id,program_id,id)
);
CREATE TABLE rti.whatsapp_reminder_events (
    id UUID PRIMARY KEY DEFAULT uuidv7(), organization_id UUID NOT NULL, program_id UUID NOT NULL,
    round_id UUID NOT NULL, enrollment_id UUID NOT NULL, command_id UUID NOT NULL,
    sent BOOLEAN NOT NULL, recipient_version BIGINT NOT NULL, actor_id UUID NOT NULL REFERENCES rti.users(id),
    actor_label TEXT NOT NULL, recorded_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    UNIQUE(organization_id,program_id,round_id,enrollment_id,command_id),
    UNIQUE(organization_id,program_id,round_id,enrollment_id,recipient_version),
    FOREIGN KEY(organization_id,program_id,round_id,enrollment_id)
        REFERENCES rti.whatsapp_reminder_recipients(organization_id,program_id,round_id,enrollment_id)
);
CREATE INDEX whatsapp_reminder_events_history ON rti.whatsapp_reminder_events(organization_id,program_id,round_id,recorded_at DESC,id DESC);
ALTER TABLE rti.whatsapp_reminder_rounds ENABLE ROW LEVEL SECURITY;
ALTER TABLE rti.whatsapp_reminder_recipients ENABLE ROW LEVEL SECURITY;
ALTER TABLE rti.whatsapp_reminder_events ENABLE ROW LEVEL SECURITY;
CREATE POLICY whatsapp_rounds_tenant ON rti.whatsapp_reminder_rounds TO rti_app
    USING(organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID)
    WITH CHECK(organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID);
CREATE POLICY whatsapp_recipients_tenant ON rti.whatsapp_reminder_recipients TO rti_app
    USING(organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID)
    WITH CHECK(organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID);
CREATE POLICY whatsapp_events_tenant ON rti.whatsapp_reminder_events TO rti_app
    USING(organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID)
    WITH CHECK(organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID);
GRANT SELECT,INSERT ON rti.whatsapp_reminder_rounds,rti.whatsapp_reminder_events TO rti_app;
GRANT SELECT,INSERT,UPDATE ON rti.whatsapp_reminder_recipients TO rti_app;

-- Extend the existing atomic program deletion; never rewrite an applied migration.
ALTER FUNCTION rti.program_deletion_counts(UUID,UUID) RENAME TO program_deletion_counts_before_whatsapp;
CREATE FUNCTION rti.program_deletion_counts(p_org UUID,p_program UUID) RETURNS JSONB
LANGUAGE sql STABLE SET search_path=pg_catalog AS $$
    SELECT original || jsonb_build_object(
        'reminderRounds',(SELECT count(*) FROM rti.whatsapp_reminder_rounds WHERE organization_id=p_org AND program_id=p_program),
        'reminderRecipients',(SELECT count(*) FROM rti.whatsapp_reminder_recipients WHERE organization_id=p_org AND program_id=p_program),
        'history',(original->>'history')::BIGINT+(SELECT count(*) FROM rti.whatsapp_reminder_events WHERE organization_id=p_org AND program_id=p_program))
    FROM (SELECT rti.program_deletion_counts_before_whatsapp(p_org,p_program) original) snapshot;
$$;
REVOKE ALL ON FUNCTION rti.program_deletion_counts(UUID,UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION rti.program_deletion_counts(UUID,UUID) TO rti_app;
CREATE OR REPLACE FUNCTION rti.delete_program(p_org UUID,p_program UUID,p_actor UUID,p_version BIGINT,p_name TEXT,p_counts JSONB)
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
    PERFORM id FROM rti.user_invitations WHERE organization_id=p_org AND id=ANY(invitation_ids) ORDER BY id FOR UPDATE;
    IF EXISTS(SELECT FROM rti.user_invitations WHERE organization_id=p_org AND id=ANY(invitation_ids)
          AND delivery_status='SENDING' AND delivery_lease_until>clock_timestamp())
       OR EXISTS(SELECT FROM rti.activity_reminder_deliveries WHERE organization_id=p_org AND program_id=p_program
          AND status='REQUESTED' AND requested_at>clock_timestamp()-interval '2 minutes') THEN RETURN 'DELIVERY_IN_PROGRESS'; END IF;
    DELETE FROM rti.session_schedule_notifications n USING rti.session_schedule_history h
        WHERE n.organization_id=h.organization_id AND n.revision_id=h.id AND h.organization_id=p_org AND h.program_id=p_program;
    FOREACH child IN ARRAY ARRAY[
        'whatsapp_reminder_events','whatsapp_reminder_recipients','whatsapp_reminder_rounds',
        'activity_notifications','activity_answer_images','activity_evaluation_answers','activity_form_response_revisions',
        'activity_evaluation_responses','activity_evaluation_questions','activity_evaluations','session_closure_acknowledgements',
        'session_schedule_history','session_schedules','activity_reminder_deliveries','program_participant_disc_profile_revisions',
        'program_participant_disc_profiles','participant_files','activity_assignments','enrollment_changes','enrollments',
        'program_activities','program_sessions','program_modules']
    LOOP EXECUTE format('DELETE FROM rti.%I WHERE organization_id=$1 AND program_id=$2',child) USING p_org,p_program; END LOOP;
    DELETE FROM rti.user_invitations WHERE organization_id=p_org AND id=ANY(invitation_ids);
    DELETE FROM rti.programs WHERE organization_id=p_org AND id=p_program;
    INSERT INTO rti.program_deletions(organization_id,program_id,actor_id) VALUES(p_org,p_program,p_actor);
    RETURN 'DELETED';
END $$;

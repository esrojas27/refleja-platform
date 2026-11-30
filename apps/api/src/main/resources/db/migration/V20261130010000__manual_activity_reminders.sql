CREATE TABLE rti.activity_reminder_deliveries (
    organization_id UUID NOT NULL,
    program_id UUID NOT NULL,
    enrollment_id UUID NOT NULL,
    command_id UUID NOT NULL,
    actor_id UUID NOT NULL REFERENCES rti.users(id),
    requested_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ,
    status TEXT NOT NULL CHECK (status IN ('REQUESTED','SENT','FAILED','UNKNOWN','SKIPPED')),
    PRIMARY KEY (organization_id,program_id,enrollment_id,command_id),
    FOREIGN KEY (organization_id,program_id,enrollment_id)
        REFERENCES rti.enrollments(organization_id,program_id,id)
);
CREATE UNIQUE INDEX activity_reminder_in_flight ON rti.activity_reminder_deliveries
    (organization_id,program_id,enrollment_id) WHERE status='REQUESTED';
CREATE INDEX activity_reminder_recent ON rti.activity_reminder_deliveries
    (organization_id,program_id,enrollment_id,requested_at DESC);
ALTER TABLE rti.activity_reminder_deliveries ENABLE ROW LEVEL SECURITY;
CREATE POLICY activity_reminder_tenant ON rti.activity_reminder_deliveries TO rti_app
    USING (organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID)
    WITH CHECK (organization_id=NULLIF(current_setting('app.current_organization_id',true),'')::UUID);
GRANT SELECT,INSERT,UPDATE ON rti.activity_reminder_deliveries TO rti_app;

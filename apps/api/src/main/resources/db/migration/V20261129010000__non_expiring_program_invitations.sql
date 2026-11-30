-- Program invitations and Cognito temporary passwords have independent lifecycles.
ALTER TABLE rti.user_invitations DROP CONSTRAINT ck_invitation_delivery_validity;
UPDATE rti.user_invitations i SET status=CASE WHEN EXISTS (
    SELECT 1 FROM rti.enrollments e WHERE e.organization_id=i.organization_id AND e.invitation_id=i.id AND e.status='INVITED'
) THEN 'PENDING' ELSE 'REVOKED' END,updated_at=now(),version=version+1 WHERE status='EXPIRED';
UPDATE rti.user_invitations SET expires_at=NULL,updated_at=now(),version=version+1 WHERE expires_at IS NOT NULL;
ALTER TABLE rti.user_invitations ADD CONSTRAINT ck_invitation_delivery_validity CHECK (
    (status='DRAFT' AND expires_at IS NULL AND delivery_status='PENDING')
    OR status='REVOKED'
    OR status IN ('PENDING','ACCEPTED'));

package com.reflejatuinterior.participation.infrastructure.persistence;

import java.util.UUID;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import org.springframework.data.jpa.repository.JpaRepository;

interface EnrollmentJpaRepository extends JpaRepository<EnrollmentJpaEntity, UUID> {
    // Pending enrollment uses the program invitation. After acceptance, role changes take effect immediately.
    String COLLABORATOR_ROLE = """
            CASE WHEN e.status = 'INVITED' AND e.invitation_id IS NOT NULL THEN EXISTS (
                SELECT 1 FROM rti.user_invitations i WHERE i.organization_id=e.organization_id
                AND i.id=e.invitation_id AND i.invited_role='COLLABORATOR'
            ) ELSE EXISTS (
                SELECT 1 FROM rti.membership_roles r WHERE r.membership_id=e.participant_membership_id
                AND r.role='COLLABORATOR'
            ) AND NOT EXISTS (
                SELECT 1 FROM rti.user_invitations i JOIN rti.membership_roles r
                ON r.membership_id=e.participant_membership_id AND r.role=i.invited_role
                WHERE i.organization_id=e.organization_id AND i.id=e.invitation_id AND i.invited_role<>'COLLABORATOR'
            ) END
            """;
    String COLLABORATORS = " FROM rti.enrollments e WHERE e.organization_id=:organizationId AND e.program_id=:programId AND " + COLLABORATOR_ROLE;
    @Query(value = "SELECT e.* " + COLLABORATORS + " ORDER BY e.id DESC",
            countQuery = "SELECT count(*) " + COLLABORATORS, nativeQuery = true)
    Page<EnrollmentJpaEntity> collaborators(UUID organizationId, UUID programId, Pageable pageable);

    @Query(value = "SELECT e.* " + COLLABORATORS + " AND e.id=:id", nativeQuery = true)
    Optional<EnrollmentJpaEntity> collaborator(UUID organizationId, UUID programId, UUID id);
    Page<EnrollmentJpaEntity> findByOrganizationIdAndProgramId(UUID organizationId, UUID programId, Pageable pageable);
    Optional<EnrollmentJpaEntity> findByOrganizationIdAndProgramIdAndId(UUID organizationId, UUID programId, UUID id);
    Optional<EnrollmentJpaEntity> findByOrganizationIdAndInvitationId(UUID organizationId, UUID invitationId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from EnrollmentJpaEntity e where e.organizationId = :organizationId and e.invitationId = :invitationId")
    Optional<EnrollmentJpaEntity> lockByInvitation(UUID organizationId, UUID invitationId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from EnrollmentJpaEntity e where e.organizationId=:org and e.programId=:program and e.id=:id")
    Optional<EnrollmentJpaEntity> lockScoped(UUID org, UUID program, UUID id);
}

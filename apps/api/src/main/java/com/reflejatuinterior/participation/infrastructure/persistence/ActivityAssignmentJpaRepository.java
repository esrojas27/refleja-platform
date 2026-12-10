package com.reflejatuinterior.participation.infrastructure.persistence;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

interface ActivityAssignmentJpaRepository extends JpaRepository<ActivityAssignmentJpaEntity, UUID> {
    boolean existsByOrganizationIdAndProgramIdAndActivityIdIn(UUID organizationId, UUID programId, java.util.Collection<UUID> activityIds);
    @Query(value = "SELECT a.* FROM rti.activity_assignments a WHERE a.organization_id=:organizationId "
            + "AND a.program_id=:programId AND a.activity_id IN (:activityIds) AND a.enrollment_id IN (SELECT e.id "
            + EnrollmentJpaRepository.COLLABORATORS + ") ORDER BY a.activity_id,a.enrollment_id", nativeQuery = true)
    List<ActivityAssignmentJpaEntity> findByOrganizationIdAndProgramIdAndActivityIdInOrderByActivityIdAscEnrollmentIdAsc(
            UUID organizationId, UUID programId, Collection<UUID> activityIds);
    List<ActivityAssignmentJpaEntity> findByOrganizationIdAndProgramIdAndEnrollmentIdOrderByActivityIdAsc(
            UUID organizationId, UUID programId, UUID enrollmentId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ActivityAssignmentJpaEntity a where a.organizationId = :organizationId "
            + "and a.programId = :programId and a.activityId = :activityId and a.enrollmentId = :enrollmentId")
    Optional<ActivityAssignmentJpaEntity> lockOwned(UUID organizationId, UUID programId,
            UUID activityId, UUID enrollmentId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from ActivityAssignmentJpaEntity a where a.organizationId = :organizationId "
            + "and a.programId = :programId and a.activityId = :activityId and a.id = :assignmentId")
    Optional<ActivityAssignmentJpaEntity> lockForReview(UUID organizationId, UUID programId,
            UUID activityId, UUID assignmentId);
}

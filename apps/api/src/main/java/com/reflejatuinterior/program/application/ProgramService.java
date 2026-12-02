package com.reflejatuinterior.program.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import com.reflejatuinterior.program.domain.InvalidProgramInput;
import com.reflejatuinterior.program.domain.NewProgram;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ProgramService {
    private final ProgramAccessPolicy policy;
    private final Programs programs;
    private final OrganizationTenantContext tenantContext;
    private final com.reflejatuinterior.program.ProgramParticipantVisibility visibility;
    ProgramService(ProgramAccessPolicy policy, Programs programs, OrganizationTenantContext tenantContext,com.reflejatuinterior.program.ProgramParticipantVisibility visibility) {
        this.policy = policy;
        this.programs = programs;
        this.tenantContext = tenantContext;
        this.visibility=visibility;
    }

    @Transactional
    public ProgramData create(String subject, UUID organizationId, String name, String description,
                              LocalDate startDate, LocalDate endDate, String requestId) {
        var context = policy.authorize(subject, organizationId, true, requestId);
        tenantContext.activate(context.organizationId());
        var created = programs.create(context.organizationId(), new NewProgram(name, description, startDate, endDate));
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                LoggerFactory.getLogger(ProgramService.class).info(
                        "action=PROGRAM_CREATED actor={} organization={} resource=Program resourceId={} requestId={} timestamp={} result=SUCCESS",
                        context.userId(), context.organizationId(), created.id(), requestId, Instant.now());
            }
        });
        return created;
    }

    @Transactional(readOnly = true)
    public ProgramPage list(String subject, UUID organizationId, int page, int size, String requestId) {
        var context = policy.authorize(subject, organizationId, false, requestId);
        tenantContext.activate(context.organizationId());
        if (page < 0) throw new InvalidProgramInput("page");
        if (size < 1 || size > 100) throw new InvalidProgramInput("size");
        if ((long) page * size > Integer.MAX_VALUE) throw new InvalidProgramInput("page");
        return context.roles().contains("CONSULTANT")?programs.list(context.organizationId(),page,size)
                :programs.listExcluding(context.organizationId(),page,size,visibility.blockedPrograms(context.organizationId(),context.membershipId()));
    }

    @Transactional
    public ProgramData transition(String subject, UUID organizationId, UUID programId, String target,
            long expectedVersion, String requestId) {
        var context = policy.authorizeConsultant(subject, organizationId, "CHANGE_PROGRAM_STATUS", requestId);
        tenantContext.activate(context.organizationId());
        if (!java.util.Set.of("ACTIVE", "COMPLETED", "CANCELLED").contains(target)) throw new InvalidProgramInput("status");
        if (expectedVersion < 0) throw new InvalidProgramInput("version");
        var changed = programs.transition(context.organizationId(), programId, target, expectedVersion);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                LoggerFactory.getLogger(ProgramService.class).info(
                        "action=PROGRAM_STATUS_CHANGED actor={} organization={} resource=Program resourceId={} previousStatus={} status={} version={} requestId={} timestamp={} result=SUCCESS",
                        context.userId(), context.organizationId(), programId, changed.previousStatus(), target,
                        changed.program().version(), requestId, Instant.now());
            }
        });
        return changed.program();
    }

    @Transactional(readOnly = true)
    public ProgramData detail(String subject, UUID organizationId, UUID programId, String requestId) {
        var context = policy.authorize(subject, organizationId, false, requestId);
        tenantContext.activate(context.organizationId());
        if(!context.roles().contains("CONSULTANT")&&visibility.blockedPrograms(context.organizationId(),context.membershipId()).contains(programId)) throw new ProgramNotFound();
        return programs.find(context.organizationId(), programId).orElseThrow(ProgramNotFound::new);
    }

    @Transactional
    public ProgramData edit(String subject, UUID org, UUID id, String name, String description,
            LocalDate start, LocalDate end, long version, String requestId) {
        var context=policy.authorizeConsultant(subject,org,"EDIT_PROGRAM",requestId);
        tenantContext.activate(context.organizationId());
        if(version<0) throw new InvalidProgramInput("version");
        return programs.edit(org,id,new NewProgram(name,description,start,end),version);
    }

    @Transactional(readOnly = true)
    public ProgramDeletionPreview deletionPreview(String subject, UUID org, UUID id, String requestId) {
        var context=policy.authorizeConsultant(subject,org,"PREVIEW_PROGRAM_DELETION",requestId);
        tenantContext.activate(context.organizationId());
        return programs.deletionPreview(org,id);
    }

    @Transactional
    public void delete(String subject, UUID org, UUID id, long version, String name,
            String previewToken, boolean confirmed, String requestId) {
        var context=policy.authorizeConsultant(subject,org,"DELETE_PROGRAM",requestId);
        tenantContext.activate(context.organizationId());
        if(!confirmed) throw new InvalidProgramInput("confirmed");
        if(version<0) throw new InvalidProgramInput("version");
        programs.delete(org,id,context.userId(),version,name,previewToken);
    }
}

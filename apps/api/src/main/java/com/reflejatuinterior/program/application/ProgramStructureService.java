package com.reflejatuinterior.program.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import com.reflejatuinterior.program.domain.NewProgramModule;
import com.reflejatuinterior.program.domain.NewProgramSession;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ProgramStructureService {
    private final ProgramAccessPolicy policy;
    private final Programs programs;
    private final ProgramStructure structure;
    private final OrganizationTenantContext tenantContext;
    private final com.reflejatuinterior.program.ProgramParticipantVisibility visibility;

    ProgramStructureService(ProgramAccessPolicy policy, Programs programs, ProgramStructure structure,
            OrganizationTenantContext tenantContext, com.reflejatuinterior.program.ProgramParticipantVisibility visibility) {
        this.policy = policy;
        this.programs = programs;
        this.structure = structure;
        this.tenantContext = tenantContext;
        this.visibility = visibility;
    }

    @Transactional(readOnly = true)
    public List<ProgramModuleData> list(String subject, UUID organizationId, UUID programId, String requestId) {
        return list(subject, organizationId, programId, false, requestId);
    }

    @Transactional(readOnly = true)
    public List<ProgramModuleData> list(String subject, UUID organizationId, UUID programId, boolean includeArchived, String requestId) {
        var context = policy.authorize(subject, organizationId, false, requestId);
        boolean consultant = context.roles().contains("CONSULTANT");
        if (!consultant && !context.roles().contains("COMPANY_ADMIN")) throw new com.reflejatuinterior.identity.OrganizationAccess.Denied();
        tenantContext.activate(context.organizationId());
        if (!consultant && visibility.blockedPrograms(organizationId, context.membershipId()).contains(programId)) throw new ProgramNotFound();
        requireProgram(context.organizationId(), programId);
        return structure.listModules(context.organizationId(), programId, includeArchived);
    }

    @Transactional
    public ProgramModuleData createModule(String subject, UUID organizationId, UUID programId,
            String name, String description, int position, String requestId) {
        var context = policy.authorizeConsultant(subject, organizationId, "CREATE_PROGRAM_MODULE", requestId);
        tenantContext.activate(context.organizationId());
        requireProgram(context.organizationId(), programId);
        requireEditable(context.organizationId(), programId);
        var created = structure.createModule(context.organizationId(), programId,
                new NewProgramModule(name, description, position));
        auditAfterCommit("PROGRAM_MODULE_CREATED", context.userId(), context.organizationId(), created.id(), requestId);
        return created;
    }

    @Transactional
    public ProgramSessionData createSession(String subject, UUID organizationId, UUID programId, UUID moduleId,
            String name, String description, String objective, LocalDate scheduledDate, int position, String youtubeUrl, String sessionObjective, String requestId) {
        var context = policy.authorizeConsultant(subject, organizationId, "CREATE_PROGRAM_SESSION", requestId);
        tenantContext.activate(context.organizationId());
        requireProgram(context.organizationId(), programId);
        requireEditable(context.organizationId(), programId);
        // Read the parent only after the program lock: a concurrent archive must
        // not be hidden by a dimension cached before acquiring that lock.
        if (structure.findModule(context.organizationId(), programId, moduleId).orElseThrow(ProgramNotFound::new).archived())
            throw new com.reflejatuinterior.program.ProgramContent.Conflict("CONTENT_ARCHIVED");
        var created = structure.createSession(context.organizationId(), programId, moduleId,
                new NewProgramSession(name, description, objective, scheduledDate, position, youtubeUrl, sessionObjective));
        auditAfterCommit("PROGRAM_SESSION_CREATED", context.userId(), context.organizationId(), created.id(), requestId);
        return created;
    }

    private void requireProgram(UUID organizationId, UUID programId) {
        if (programs.find(organizationId, programId).isEmpty()) throw new ProgramNotFound();
    }

    private void requireEditable(UUID organizationId, UUID programId) {
        programs.requireEditable(organizationId, programId);
    }

    private void auditAfterCommit(String action, UUID actor, UUID organizationId, UUID resourceId, String requestId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                LoggerFactory.getLogger(ProgramStructureService.class).info(
                        "action={} actor={} organization={} resourceId={} requestId={} timestamp={} result=SUCCESS",
                        action, actor, organizationId, resourceId, requestId, Instant.now());
            }
        });
    }
}

package com.reflejatuinterior.participation.application;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import com.reflejatuinterior.identity.CollaboratorInvitations;
import com.reflejatuinterior.identity.CollaboratorAccess;
import com.reflejatuinterior.identity.OrganizationAccess;
import com.reflejatuinterior.identity.ParticipantIdentityAdministration;
import com.reflejatuinterior.organization.OrganizationDirectory;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import com.reflejatuinterior.participation.domain.InvalidEnrollmentInput;
import com.reflejatuinterior.participation.domain.NewCollaborator;
import com.reflejatuinterior.program.ProgramDirectory;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class EnrollmentService {
    private final OrganizationAccess access;
    private final OrganizationDirectory organizations;
    private final ProgramDirectory programs;
    private final CollaboratorInvitations invitations;
    private final CollaboratorAccess collaboratorAccess;
    private final Enrollments enrollments;
    private final OrganizationTenantContext tenantContext;
    private final TransactionTemplate transactions;
    private final ParticipantIdentityAdministration identities;
    private final EnrollmentChanges changes;
    private final com.reflejatuinterior.program.ProgramParticipantVisibility visibility;

    EnrollmentService(OrganizationAccess access, OrganizationDirectory organizations, ProgramDirectory programs,
                      CollaboratorInvitations invitations, CollaboratorAccess collaboratorAccess,
                      Enrollments enrollments, OrganizationTenantContext tenantContext,
                      PlatformTransactionManager transactionManager,ParticipantIdentityAdministration identities,EnrollmentChanges changes,
                      com.reflejatuinterior.program.ProgramParticipantVisibility visibility) {
        this.access = access; this.organizations = organizations; this.programs = programs;
        this.invitations = invitations; this.collaboratorAccess = collaboratorAccess; this.enrollments = enrollments;
        this.tenantContext = tenantContext;
        this.transactions = new TransactionTemplate(transactionManager);
        this.identities=identities; this.changes=changes;
        this.visibility=visibility;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public EnrollmentResponse create(String subject, UUID organizationId, UUID programId,
                                     String email, String firstName, String lastName,
                                     CollaboratorInvitations.InvitedRole role, String requestId) {
        // No external side effect before authorization, resource scoping and validation.
        transactions.execute(status -> {
            var context = authorize(subject, organizationId, programId, requestId);
            requireEditable(context.organizationId(), programId);
            return context;
        });
        var input = new NewCollaborator(email, firstName, lastName);
        var person = new CollaboratorInvitations.Person(input.email(), input.firstName(), input.lastName());
        var invitedRole = role == null ? CollaboratorInvitations.InvitedRole.COLLABORATOR : role;
        var account = invitations.provision(person);
        var created = transactions.execute(status -> {
            // The external round trip must not preserve a stale authorization decision.
            var context = authorize(subject, organizationId, programId, requestId);
            requireEditable(context.organizationId(), programId);
            var invitation = invitations.create(organizationId, context.userId(), account, person, invitedRole);
            var enrollment = enrollments.create(organizationId, programId, invitation.membershipId(), invitation.id());
            var roles=identities.inspect(organizationId,enrollment.membershipId()).roles();
            changes.record(null,enrollment,"INVITED",Set.of(),roles,context.userId(),actorLabel(context),"Persona registrada; invitación sin enviar.",requestId);
            auditAfterCommit("PROGRAM_PARTICIPANT_REGISTERED", context.userId(), organizationId, enrollment.id(), requestId);
            return response(enrollment);
        });
        return created;
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public InvitationBatch sendInvitations(String subject, UUID organizationId, UUID programId, String requestId) {
        // Snapshot the whole program, not the page visible in the browser. New registrations
        // made after this snapshot belong to the next explicit send action.
        var candidates = transactions.execute(status -> {
            authorize(subject, organizationId, programId, requestId);
            requireEditable(organizationId, programId);
            return enrollments.findInvited(organizationId, programId);
        });
        int sent = 0, failed = 0, inProgress = 0, skipped = 0;
        var failures = new ArrayList<FailedInvitation>();
        for (var candidate : candidates) {
            var current = transactions.execute(status -> {
                // Recheck authorization and participant state between provider round trips.
                authorize(subject, organizationId, programId, requestId);
                requireEditable(organizationId, programId);
                var row = enrollments.find(organizationId, programId, candidate.id()).orElse(null);
                if (row == null || !"INVITED".equals(row.status()) || row.invitationId() == null) return null;
                var enrollment = response(row);
                if (!Set.of("DRAFT", "PENDING").contains(enrollment.invitation().status())
                        || "SENT".equals(enrollment.invitation().deliveryStatus())
                        || !Set.of("ACTIVE", "PENDING").contains(enrollment.access().membershipStatus())
                        || !Set.of("ACTIVE", "INVITED").contains(enrollment.access().userStatus())) return null;
                return enrollment;
            });
            if (current == null) { skipped++; continue; }
            try {
                var delivered = deliver(current, requestId);
                switch (delivered.invitation().deliveryStatus()) {
                    case "SENT" -> sent++;
                    case "SENDING" -> inProgress++;
                    default -> {
                        failed++;
                        failures.add(new FailedInvitation(current.id(), current.participant().email()));
                    }
                }
            } catch (CollaboratorInvitations.Unavailable | CollaboratorInvitations.Expired
                     | CollaboratorInvitations.Conflict | CollaboratorInvitations.Denied exception) {
                // A recipient can be revoked or disabled while the batch is running.
                skipped++;
            }
        }
        LoggerFactory.getLogger(EnrollmentService.class).info(
                "action=PROGRAM_INVITATIONS_BATCH organization={} program={} requestId={} sent={} failed={} inProgress={} skipped={}",
                organizationId, programId, requestId, sent, failed, inProgress, skipped);
        return new InvitationBatch(sent, failed, inProgress, skipped, failures);
    }

    @Transactional(readOnly = true)
    public EnrollmentPage list(String subject, UUID organizationId, UUID programId, int page, int size, String requestId) {
        var actor = authorize(subject, organizationId, programId, requestId, true);
        validatePage(page, size);
        var result = actor.roles().contains("CONSULTANT") ? enrollments.list(organizationId, programId, page, size)
                : enrollments.collaborators(organizationId, programId, page, size);
        return new EnrollmentPage(result.items().stream().map(item -> actor.roles().contains("CONSULTANT") ? response(item)
                : new EnrollmentResponse(item.id(), organizationId, programId, item.status(),
                    invitations.participant(organizationId, item.membershipId()), null, item.version(), null, null)).toList(), page, size,
                result.totalElements(), result.totalPages());
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public EnrollmentResponse retryDelivery(String subject, UUID organizationId, UUID programId,
                                            UUID enrollmentId, String requestId) {
        var existing = transactions.execute(status -> {
            authorize(subject, organizationId, programId, requestId);
            requireEditable(organizationId, programId);
            var enrollment = enrollments.find(organizationId, programId, enrollmentId).orElseThrow(EnrollmentNotFound::new);
            if (enrollment.invitationId() == null || !"INVITED".equals(enrollment.status())) throw new EnrollmentConflict();
            return response(enrollment);
        });
        return deliver(existing, requestId);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public boolean welcomeAvailable(String subject, UUID org, UUID program, UUID enrollment, String requestId) {
        var current = transactions.execute(status -> {
            var context=welcomeContext(subject,org,program,enrollment,requestId);
            return context==null?null:invitations.findInOrganization(org,context.invitation().id());
        });
        return current != null && invitations.welcomeAvailable(current);
    }

    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public EnrollmentResponse resendWelcome(String subject, UUID org, UUID program, UUID enrollment, String requestId) {
        var current = transactions.execute(status -> {
            var actor=authorize(subject,org,program,requestId);
            requireEditable(org,program);
            enrollments.lock(org,program,enrollment);
            var context=welcomeContext(subject,org,program,enrollment,requestId);
            if(context==null) throw new EnrollmentConflict();
            return new WelcomeContext(actor.userId(),context);
        });
        CollaboratorInvitations.Invitation delivered;
        try { delivered=invitations.resendWelcome(org,current.enrollment().invitation().id()); }
        catch(RuntimeException exception){
            LoggerFactory.getLogger(EnrollmentService.class).info(
                "action=PARTICIPANT_WELCOME_REQUESTED actor={} organization={} program={} enrollment={} requestId={} timestamp={} result=REJECTED",
                current.actor(),org,program,enrollment,requestId,Instant.now());
            throw exception;
        }
        LoggerFactory.getLogger(EnrollmentService.class).info(
            "action=PARTICIPANT_WELCOME_REQUESTED actor={} organization={} program={} enrollment={} requestId={} timestamp={} result={}",
            current.actor(),org,program,enrollment,requestId,Instant.now(),delivered.deliveryStatus());
        return transactions.execute(status -> {authorize(subject,org,program,requestId);return response(enrollments.find(org,program,enrollment).orElseThrow(EnrollmentNotFound::new));});
    }

    private EnrollmentResponse welcomeContext(String subject,UUID org,UUID program,UUID enrollment,String requestId) {
        authorize(subject,org,program,requestId);
        var state=programs.find(org,program).orElseThrow(EnrollmentNotFound::new).status();
        var row=enrollments.find(org,program,enrollment).orElseThrow(EnrollmentNotFound::new);
        if(Set.of("COMPLETED","CANCELLED").contains(state)||!"INVITED".equals(row.status())||row.invitationId()==null) return null;
        var current=response(row);
        if(!Set.of("DRAFT","PENDING").contains(current.invitation().status())
            ||!Set.of("ACTIVE","INVITED").contains(current.access().userStatus())
            ||!Set.of("ACTIVE","PENDING").contains(current.access().membershipStatus())) return null;
        return current;
    }
    private record WelcomeContext(UUID actor,EnrollmentResponse enrollment) {}

    @Transactional(readOnly = true)
    public InvitationPage invitations(String subject, int page, int size) {
        validatePage(page, size);
        var result = invitations.listOwned(subject, page, size);
        var items = result.items().stream().map(invitation -> {
            tenantContext.activate(invitation.organizationId());
            var enrollment = enrollments.findByInvitation(invitation.organizationId(), invitation.id()).orElseThrow(EnrollmentNotFound::new);
            var organization = organizations.findSummaries(Set.of(invitation.organizationId())).stream()
                    .findFirst().orElseThrow(EnrollmentNotFound::new);
            var program = programs.find(invitation.organizationId(), enrollment.programId()).orElseThrow(EnrollmentNotFound::new);
            return new InvitationResponse(invitation.id(), organization.id(), organization.name(), program.id(), program.name(),
                    invitation.role().name(), invitation.status(), invitation.expiresAt());
        }).toList();
        return new InvitationPage(items, page, size, result.totalElements(), result.totalPages());
    }

    @Transactional
    public AcceptanceResponse accept(String subject, UUID invitationId, String requestId) {
        // This endpoint intentionally permits INVITED users, but only for their own invitation.
        var owned = invitations.findOwned(subject, invitationId);
        tenantContext.activate(owned.organizationId());
        var located = enrollments.findByInvitation(owned.organizationId(), invitationId).orElseThrow(EnrollmentNotFound::new);
        var organization = organizations.findSummaries(Set.of(owned.organizationId())).stream()
                .filter(o -> "ACTIVE".equals(o.status())).findFirst().orElseThrow(CollaboratorInvitations.Denied::new);
        var program=programs.lock(organization.id(),located.programId()).orElseThrow(EnrollmentNotFound::new);
        var enrollment=enrollments.lock(organization.id(),located.programId(),located.id());
        if(!invitationId.equals(enrollment.invitationId())) throw new EnrollmentConflict();
        // Retrying an already accepted invitation remains a read-compatible no-op after closure.
        if (!"ACCEPTED".equals(owned.status())) program.requireEditable();
        if (!Set.of("INVITED", "ACTIVE").contains(enrollment.status())) throw new EnrollmentConflict();
        var previousRoles=identities.inspect(organization.id(),enrollment.membershipId()).roles();
        var accepted = invitations.accept(subject, invitationId);
        var activated = enrollments.activate(accepted.organizationId(), invitationId);
        if (!"ACCEPTED".equals(owned.status())) {
            var person=invitations.participant(organization.id(),enrollment.membershipId());
            changes.record(enrollment,activated,"ACCEPTED",previousRoles,identities.inspect(organization.id(),enrollment.membershipId()).roles(),
                    person.userId(),personLabel(person),"Invitación aceptada por su destinatario.",requestId);
            auditAfterCommit("INVITATION_ACCEPTED", accepted.userId(), accepted.organizationId(), activated.id(), requestId);
        }
        return new AcceptanceResponse(accepted.id(), accepted.role().name(), accepted.status(), activated.id(), activated.status());
    }

    @Transactional(readOnly = true)
    public MyProgramPage myPrograms(String subject, int page, int size, String requestId) {
        validatePage(page, size);
        var context = collaboratorContext(subject, requestId, null);
        var memberships = orderedMemberships(context);
        var items = new ArrayList<MyProgramResponse>(size);
        long skipped = (long) page * size;
        long total = 0;

        for (var membership : memberships) {
            long tenantOffset = skipped;
            int remaining = size - items.size();
            tenantContext.activate(membership.organizationId());
            long count = enrollments.countOwned(membership.organizationId(), membership.id());
            TenantPrograms tenantPrograms;
            if (remaining == 0 || tenantOffset >= count) {
                tenantPrograms = new TenantPrograms(count, List.of());
            } else {
                var rows = enrollments.listOwned(
                        membership.organizationId(), membership.id(), (int) tenantOffset, remaining);
                tenantPrograms = new TenantPrograms(count, rows.stream()
                        .map(row -> myProgram(row, membership)).toList());
            }
            total += tenantPrograms.total();
            if (skipped >= tenantPrograms.total()) {
                skipped -= tenantPrograms.total();
            } else {
                skipped = 0;
                items.addAll(tenantPrograms.items());
            }
        }
        long pages = total / size + (total % size == 0 ? 0 : 1);
        return new MyProgramPage(items, page, size, total, (int) Math.min(Integer.MAX_VALUE, pages));
    }

    @Transactional(readOnly = true)
    public MyProgramResponse myProgram(String subject, UUID programId, String requestId) {
        var context = collaboratorContext(subject, requestId, programId);
        for (var membership : orderedMemberships(context)) {
            tenantContext.activate(membership.organizationId());
            Optional<MyProgramResponse> found = enrollments.findOwned(
                            membership.organizationId(), membership.id(), programId)
                    .map(enrollment -> myProgram(enrollment, membership));
            if (found.isPresent()) {
                return found.get();
            }
        }
        deniedProgram(context.userId(), programId, requestId);
        throw new MyProgramNotFound();
    }

    private CollaboratorAccess.Context collaboratorContext(String subject, String requestId, UUID programId) {
        try {
            return collaboratorAccess.resolve(subject);
        } catch (CollaboratorAccess.Denied exception) {
            deniedProgram(null, programId, requestId);
            throw exception;
        }
    }

    private MyProgramResponse myProgram(Enrollments.Data enrollment, CollaboratorAccess.Membership membership) {
        if (!membership.id().equals(enrollment.membershipId())
                || !membership.organizationId().equals(enrollment.organizationId())) {
            throw new MyProgramNotFound();
        }
        var program = programs.find(enrollment.organizationId(), enrollment.programId())
                .orElseThrow(MyProgramNotFound::new);
        return new MyProgramResponse(program.id(), program.organizationId(), membership.organizationName(), program.name(),
                program.description(), program.status(), program.startDate(), program.endDate(), program.version(), enrollment.status());
    }

    private static List<CollaboratorAccess.Membership> orderedMemberships(CollaboratorAccess.Context context) {
        return context.memberships().stream()
                .sorted(Comparator.comparing(CollaboratorAccess.Membership::organizationId))
                .toList();
    }

    private static void deniedProgram(UUID actor, UUID programId, String requestId) {
        LoggerFactory.getLogger(EnrollmentService.class).info(
                "action=PROGRAM_ACCESS_DENIED actor={} resource=Program resourceId={} requestId={} timestamp={} result=DENIED",
                actor, programId, requestId, Instant.now());
    }

    private OrganizationAccess.Context authorize(String subject, UUID organizationId, UUID programId, String requestId) {
        return authorize(subject, organizationId, programId, requestId, false);
    }

    private OrganizationAccess.Context authorize(String subject, UUID organizationId, UUID programId, String requestId, boolean allowHr) {
        OrganizationAccess.Context context;
        try { context = access.resolve(subject, organizationId); }
        catch (OrganizationAccess.Unavailable exception) {
            deniedAudit(null, organizationId, programId, requestId);
            throw new EnrollmentNotFound();
        } catch (OrganizationAccess.Denied exception) {
            deniedAudit(null, organizationId, programId, requestId);
            throw exception;
        }
        if (!context.roles().contains("CONSULTANT") && !(allowHr && context.roles().contains("COMPANY_ADMIN"))) {
            deniedAudit(context.userId(), organizationId, programId, requestId);
            throw new OrganizationAccess.Denied();
        }
        tenantContext.activate(context.organizationId());
        if (programs.find(context.organizationId(), programId).isEmpty()
                || !context.roles().contains("CONSULTANT") && visibility.blockedPrograms(organizationId, context.membershipId()).contains(programId)) {
            deniedAudit(context.userId(), organizationId, programId, requestId);
            throw new EnrollmentNotFound();
        }
        return context;
    }

    EnrollmentResponse response(Enrollments.Data enrollment) {
        var participant = invitations.participant(enrollment.organizationId(), enrollment.membershipId());
        var invitation = enrollment.invitationId() == null ? null
                : invitationInfo(invitations.findInOrganization(enrollment.organizationId(), enrollment.invitationId()));
        return new EnrollmentResponse(enrollment.id(), enrollment.organizationId(), enrollment.programId(), enrollment.status(),
                participant, invitation,enrollment.version(),enrollment.suspendedFromStatus(),identities.inspect(enrollment.organizationId(),enrollment.membershipId()));
    }
    String actorLabel(OrganizationAccess.Context actor) { return personLabel(invitations.participant(actor.organizationId(),actor.membershipId())); }
    private static String personLabel(CollaboratorInvitations.Participant person) {
        var name=java.util.stream.Stream.of(person.firstName(),person.lastName()).filter(s->s!=null&&!s.isBlank()).collect(java.util.stream.Collectors.joining(" "));
        return name.isBlank()?person.email():name;
    }

    private void requireEditable(UUID organizationId, UUID programId) {
        programs.lock(organizationId, programId).orElseThrow(EnrollmentNotFound::new).requireEditable();
    }

    private EnrollmentResponse deliver(EnrollmentResponse enrollment, String requestId) {
        try {
            var delivered = invitations.dispatch(enrollment.organizationId(), enrollment.invitation().id());
            return new EnrollmentResponse(enrollment.id(), enrollment.organizationId(), enrollment.programId(), enrollment.status(),
                    enrollment.participant(), invitationInfo(delivered),enrollment.version(),enrollment.suspendedFromStatus(),enrollment.access());
        } catch (CollaboratorInvitations.DeliveryUnavailable exception) {
            // A completed enrollment must remain discoverable even when AWS or delivery bookkeeping fails.
            LoggerFactory.getLogger(EnrollmentService.class).warn(
                    "action=INVITATION_DELIVERY organization={} resource=Enrollment resourceId={} requestId={} timestamp={} result=NOT_CONFIRMED",
                    enrollment.organizationId(), enrollment.id(), requestId, Instant.now());
            return enrollment;
        }
    }

    private static InvitationInfo invitationInfo(CollaboratorInvitations.Invitation i) {
        return new InvitationInfo(i.id(), i.role().name(), i.status(), i.expiresAt(), i.deliveryStatus());
    }

    private static void validatePage(int page, int size) {
        if (page < 0 || (long) page * size > Integer.MAX_VALUE) throw new InvalidEnrollmentInput("page");
        if (size < 1 || size > 100) throw new InvalidEnrollmentInput("size");
    }

    private static void auditAfterCommit(String action, UUID actor, UUID organizationId, UUID enrollmentId, String requestId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                LoggerFactory.getLogger(EnrollmentService.class).info(
                        "action={} actor={} organization={} resource=Enrollment resourceId={} requestId={} timestamp={} result=SUCCESS",
                        action, actor, organizationId, enrollmentId, requestId, Instant.now());
            }
        });
    }

    private static void deniedAudit(UUID actor, UUID organizationId, UUID programId, String requestId) {
        LoggerFactory.getLogger(EnrollmentService.class).info(
                "action=ENROLLMENT_ACCESS_DENIED actor={} organization={} resource=Program resourceId={} requestId={} timestamp={} result=DENIED",
                actor, organizationId, programId, requestId, Instant.now());
    }

    public record InvitationInfo(UUID id, String role, String status, Instant expiresAt, String deliveryStatus) {}
    public record FailedInvitation(UUID enrollmentId, String email) {}
    public record InvitationBatch(int sent, int failed, int inProgress, int skipped, List<FailedInvitation> failures) {
        public InvitationBatch { failures = List.copyOf(failures); }
    }
    public record EnrollmentResponse(UUID id, UUID organizationId, UUID programId, String status,
                                     CollaboratorInvitations.Participant participant, InvitationInfo invitation,
                                     long version,String suspendedFromStatus,ParticipantIdentityAdministration.State access) {}
    public record EnrollmentPage(List<EnrollmentResponse> items, int page, int size, long totalElements, int totalPages) {
        public EnrollmentPage { items = List.copyOf(items); }
    }
    public record InvitationResponse(UUID id, UUID organizationId, String organizationName, UUID programId,
                                     String programName, String role, String status, Instant expiresAt) {}
    public record InvitationPage(List<InvitationResponse> items, int page, int size, long totalElements, int totalPages) {
        public InvitationPage { items = List.copyOf(items); }
    }
    public record AcceptanceResponse(UUID invitationId, String role, String status, UUID enrollmentId, String enrollmentStatus) {}
    public record MyProgramResponse(UUID id, UUID organizationId, String organizationName, String name,
                                    String description, String status, java.time.LocalDate startDate,
                                    java.time.LocalDate endDate, long version, String enrollmentStatus) {}
    public record MyProgramPage(List<MyProgramResponse> items, int page, int size, long totalElements, int totalPages) {
        public MyProgramPage { items = List.copyOf(items); }
    }
    private record TenantPrograms(long total, List<MyProgramResponse> items) {}
}

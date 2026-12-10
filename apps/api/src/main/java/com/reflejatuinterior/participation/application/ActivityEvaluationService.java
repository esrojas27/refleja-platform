package com.reflejatuinterior.participation.application;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.LinkedHashMap;
import com.reflejatuinterior.participation.domain.EvaluationQuestionType;
import java.util.Set;
import java.util.UUID;
import com.reflejatuinterior.identity.CollaboratorAccess;
import com.reflejatuinterior.identity.OrganizationAccess;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import com.reflejatuinterior.participation.domain.QuestionAnswers;
import com.reflejatuinterior.participation.domain.InvalidActivitySurveyResponse;
import com.reflejatuinterior.program.ProgramActivities;
import com.reflejatuinterior.program.ProgramDirectory;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
public class ActivityEvaluationService {
    private final OrganizationAccess organizationAccess;
    private final ProgramDirectory programs;
    private final ProgramActivities activities;
    private final ActivityEvaluations evaluations;
    private final ActivityEvaluationResponses responses;
    private final CollaboratorAccess collaboratorAccess;
    private final Enrollments enrollments;
    private final ActivityAssignments assignments;
    private final OrganizationTenantContext tenantContext;
    private final SessionForms sessionForms;
    private final ProgramJourney journey;
    private final ActivityService activityAccess;

    ActivityEvaluationService(OrganizationAccess organizationAccess, ProgramDirectory programs,
            ProgramActivities activities, ActivityEvaluations evaluations, ActivityEvaluationResponses responses,
            CollaboratorAccess collaboratorAccess, Enrollments enrollments, ActivityAssignments assignments,
            OrganizationTenantContext tenantContext, SessionForms sessionForms,ProgramJourney journey, ActivityService activityAccess) {
        this.organizationAccess = organizationAccess; this.programs = programs; this.activities = activities;
        this.evaluations = evaluations; this.responses = responses; this.collaboratorAccess = collaboratorAccess;
        this.enrollments = enrollments; this.assignments = assignments; this.tenantContext = tenantContext;
        this.sessionForms=sessionForms;
        this.journey=journey;
        this.activityAccess=activityAccess;
    }

    @Transactional
    public ActivityEvaluations.Evaluation create(String subject, UUID organizationId, UUID programId,
            UUID activityId, String title, String instructions,
            List<ActivityEvaluations.QuestionInput> questions, String requestId) {
        var context = authorize(subject, organizationId, programId, "CREATE_ACTIVITY_EVALUATION", requestId);
        programs.lock(context.organizationId(), programId).orElseThrow(ProgramActivities.Missing::new).requireEditable();
        if (assignments.listByActivities(context.organizationId(), programId, List.of(activityId)).stream().anyMatch(a -> a.submittedAt() != null))
            throw new com.reflejatuinterior.program.ProgramContent.Conflict("CONTENT_HAS_SUBMISSIONS");
        if (activities.findAll(context.organizationId(), programId, List.of(activityId)).isEmpty()) {
            throw new ProgramActivities.Missing();
        }
        var created = evaluations.create(context.organizationId(), programId, activityId,
                title, instructions, questions);
        auditAfterCommit(context.userId(), context.organizationId(), created.id(), requestId);
        return created;
    }

    @Transactional(readOnly = true)
    public List<ActivityEvaluations.Evaluation> list(String subject, UUID organizationId, UUID programId,
            String requestId) {
        activityAccess.authorize(subject, organizationId, programId, "VIEW_ACTIVITY_EVALUATIONS", requestId, true);
        return evaluations.list(organizationId, programId);
    }

    @Transactional
    public SurveySubmission submit(String subject, UUID programId, UUID activityId,
            List<ActivityEvaluationResponses.AnswerInput> input, long version, String requestId) {
        return submit(subject, programId, activityId, input, version, Map.of(), requestId);
    }

    @Transactional
    public SurveySubmission submit(String subject, UUID programId, UUID activityId,
            List<ActivityEvaluationResponses.AnswerInput> input, long version, Map<UUID, byte[]> uploads, String requestId) {
        var owned = authorizeOwned(subject, programId, activityId, requestId);
        journey.requireActivity(owned.organizationId(),programId,owned.enrollmentId(),activityId);
        var evaluation = evaluations.find(owned.organizationId(), programId, activityId)
                .orElseThrow(ProgramActivities.Missing::new);
        var activity=activities.findAll(owned.organizationId(),programId,List.of(activityId)).stream().findFirst().orElseThrow(ActivityAssignmentNotFound::new);
        if(sessionForms.isClosed(owned.organizationId(),programId,activity.sessionId(),owned.enrollmentId()))
            throw new com.reflejatuinterior.program.ProgramContent.Conflict("SESSION_ALREADY_COMPLETED");
        if(version!=owned.assignment().version()) throw new com.reflejatuinterior.program.ProgramContent.Conflict("CONTENT_VERSION_CONFLICT");
        if (!Set.of("ASSIGNED","CHANGES_REQUESTED").contains(owned.assignment().status())) {
            throw new ActivityWorkflowConflict();
        }
        var previous=responses.findByAssignment(owned.organizationId(),programId,owned.assignment().id());
        var newImages = new LinkedHashMap<UUID, ActivityEvaluationResponses.Image>();
        var remaining = new LinkedHashMap<>(uploads);
        var cleanAnswers = validate(evaluation, input, (question, answer) -> {
            if (question.type() != EvaluationQuestionType.IMAGE) return clean(question, answer);
            var bytes = remaining.remove(question.id());
            if (bytes == null) {
                if (answer.values().size() != 1 || previous.stream().flatMap(response -> response.answers().stream())
                        .noneMatch(old -> old.questionId().equals(question.id()) && old.values().equals(answer.values()))) {
                    throw new InvalidActivitySurveyResponse("answers");
                }
                return answer;
            }
            if (!answer.values().isEmpty()) throw new InvalidActivitySurveyResponse("answers");
            var id = UUID.randomUUID();
            newImages.put(id, ActivityImageFormat.validate(bytes));
            return new ActivityEvaluationResponses.AnswerInput(question.id(), List.of(id.toString()));
        });
        if (!remaining.isEmpty()) throw new InvalidActivitySurveyResponse("answers");
        var created = previous.isPresent()?responses.replace(owned.organizationId(),programId,owned.assignment().id(),cleanAnswers)
            :responses.create(owned.organizationId(), programId, activityId, evaluation.id(),owned.assignment().id(), owned.enrollmentId(), cleanAnswers);
        newImages.forEach((id, image) -> responses.storeImage(owned.organizationId(), programId, created.id(), id, image));
        assignments.submit(owned.organizationId(),programId,activityId,owned.enrollmentId(),null).orElseThrow(ActivityAssignmentNotFound::new);
        auditSurveyAfterCommit(owned.userId(), owned.organizationId(), created.id(), requestId);
        return new SurveySubmission(evaluation.id(), "COMPLETED", created.completedAt(), created.answers());
    }

    @Transactional(readOnly = true)
    public ActivityEvaluationResponses.Image reviewedImage(String subject, UUID org, UUID program, UUID imageId, String requestId) {
        var actor = activityAccess.authorize(subject, org, program, "VIEW_ACTIVITY_IMAGE", requestId, true);
        return responses.findImage(org, program, imageId, null, !actor.roles().contains("CONSULTANT"))
                .orElseThrow(ActivityAssignmentNotFound::new);
    }

    @Transactional(readOnly = true)
    public ActivityEvaluationResponses.Image ownedImage(String subject, UUID program, UUID imageId) {
        for (var membership : collaboratorAccess.resolve(subject).memberships()) {
            var org = membership.organizationId();
            tenantContext.activate(org);
            var enrollment = enrollments.findOwned(org, membership.id(), program);
            if (enrollment.isPresent() && programs.find(org, program).filter(item -> item.activated()).isPresent()) {
                return responses.findImage(org, program, imageId, enrollment.get().id())
                        .orElseThrow(ActivityAssignmentNotFound::new);
            }
        }
        throw new ActivityAssignmentNotFound();
    }

    private OwnedContext authorizeOwned(String subject, UUID programId, UUID activityId, String requestId) {
        CollaboratorAccess.Context context;
        try {
            context = collaboratorAccess.resolve(subject);
        } catch (CollaboratorAccess.Denied exception) {
            denied(null, null, programId, "COMPLETE_ACTIVITY_SURVEY", requestId);
            throw exception;
        }
        for (var membership : context.memberships().stream()
                .sorted(Comparator.comparing(CollaboratorAccess.Membership::organizationId)).toList()) {
            tenantContext.activate(membership.organizationId());
            var enrollment = enrollments.findOwned(membership.organizationId(), membership.id(), programId);
            if (enrollment.isEmpty()) continue;
            programs.lock(membership.organizationId(), programId).orElseThrow(MyProgramNotFound::new).requireActive();
            var currentEnrollment=enrollments.lock(membership.organizationId(),programId,enrollment.get().id());
            if(!Set.of("ACTIVE","COMPLETED").contains(currentEnrollment.status())) throw new ActivityAssignmentNotFound();
            if(!"ACTIVE".equals(currentEnrollment.status())) throw new EnrollmentAdministrationConflict("PARTICIPATION_READ_ONLY");
            var assignment = assignments.listOwned(membership.organizationId(), programId, enrollment.get().id())
                    .stream().filter(item -> item.activityId().equals(activityId)).findFirst()
                    .orElseThrow(ActivityAssignmentNotFound::new);
            return new OwnedContext(context.userId(), membership.organizationId(), enrollment.get().id(), assignment);
        }
        denied(context.userId(), null, programId, "COMPLETE_ACTIVITY_SURVEY", requestId);
        throw new ActivityAssignmentNotFound();
    }

    static List<ActivityEvaluationResponses.AnswerInput> validate(ActivityEvaluations.Evaluation evaluation,
            List<ActivityEvaluationResponses.AnswerInput> input) {
        return validate(evaluation, input, ActivityEvaluationService::clean);
    }

    private static List<ActivityEvaluationResponses.AnswerInput> validate(ActivityEvaluations.Evaluation evaluation,
            List<ActivityEvaluationResponses.AnswerInput> input,
            java.util.function.BiFunction<ActivityEvaluations.Question, ActivityEvaluationResponses.AnswerInput,
                    ActivityEvaluationResponses.AnswerInput> cleanAnswer) {
        if (input == null || input.size() != evaluation.questions().size()) {
            throw new InvalidActivitySurveyResponse("answers");
        }
        var questionIds = input.stream().map(ActivityEvaluationResponses.AnswerInput::questionId)
                .collect(java.util.stream.Collectors.toSet());
        if (questionIds.size() != input.size() || !questionIds.equals(evaluation.questions().stream()
                .map(ActivityEvaluations.Question::id).collect(java.util.stream.Collectors.toSet()))) {
            throw new InvalidActivitySurveyResponse("answers");
        }
        return evaluation.questions().stream().sorted(Comparator.comparingInt(ActivityEvaluations.Question::position))
                .map(question -> cleanAnswer.apply(question, input.stream().filter(answer -> answer.questionId().equals(question.id()))
                        .findFirst().orElseThrow(() -> new InvalidActivitySurveyResponse("answers"))))
                .toList();
    }

    private static ActivityEvaluationResponses.AnswerInput clean(ActivityEvaluations.Question question,
            ActivityEvaluationResponses.AnswerInput answer) {
        return new ActivityEvaluationResponses.AnswerInput(question.id(),
                QuestionAnswers.clean(question.type(), question.options(), answer.values()));
    }

    private OrganizationAccess.Context authorize(String subject, UUID organizationId, UUID programId,
            String operation, String requestId) {
        OrganizationAccess.Context context;
        try {
            context = organizationAccess.resolve(subject, organizationId);
        } catch (OrganizationAccess.Unavailable exception) {
            denied(null, organizationId, programId, operation, requestId);
            throw new ProgramActivities.Missing();
        } catch (OrganizationAccess.Denied exception) {
            denied(null, organizationId, programId, operation, requestId);
            throw exception;
        }
        if (!context.roles().contains("CONSULTANT")) {
            denied(context.userId(), organizationId, programId, operation, requestId);
            throw new OrganizationAccess.Denied();
        }
        tenantContext.activate(context.organizationId());
        if (programs.find(context.organizationId(), programId).isEmpty()) {
            throw new ProgramActivities.Missing();
        }
        return context;
    }

    private static void auditAfterCommit(UUID actor, UUID organizationId, UUID evaluationId, String requestId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                LoggerFactory.getLogger(ActivityEvaluationService.class).info(
                        "action=ACTIVITY_EVALUATION_CREATED actor={} organization={} resource=ActivityEvaluation resourceId={} requestId={} timestamp={} result=SUCCESS",
                        actor, organizationId, evaluationId, requestId, Instant.now());
            }
        });
    }

    private static void auditSurveyAfterCommit(UUID actor, UUID organizationId, UUID responseId, String requestId) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCommit() {
                LoggerFactory.getLogger(ActivityEvaluationService.class).info(
                        "action=ACTIVITY_SURVEY_COMPLETED actor={} organization={} resource=ActivityEvaluationResponse resourceId={} requestId={} timestamp={} result=SUCCESS",
                        actor, organizationId, responseId, requestId, Instant.now());
            }
        });
    }

    private static void denied(UUID actor, UUID organizationId, UUID programId,
            String operation, String requestId) {
        LoggerFactory.getLogger(ActivityEvaluationService.class).info(
                "action=AUTHORIZATION_DENIED operation={} actor={} organization={} resource=Program resourceId={} requestId={} timestamp={} result=DENIED",
                operation, actor, organizationId, programId, requestId, Instant.now());
    }

    private record OwnedContext(UUID userId, UUID organizationId, UUID enrollmentId,
                                ActivityAssignments.Data assignment) {}
    public record SurveySubmission(UUID evaluationId, String status, Instant completedAt,
            List<ActivityEvaluationResponses.Answer> answers) {}
}

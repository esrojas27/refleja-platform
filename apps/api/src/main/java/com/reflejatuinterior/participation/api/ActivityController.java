package com.reflejatuinterior.participation.api;

import java.net.URI;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import com.reflejatuinterior.participation.application.ActivityService;
import com.reflejatuinterior.participation.domain.ActivityReviewDecision;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@SecurityRequirement(name = "cognitoAccessToken")
@ApiResponse(responseCode = "401", description = "Missing or invalid Cognito access token")
class ActivityController {
    private final ActivityService service;

    ActivityController(ActivityService service) { this.service = service; }

    @GetMapping(path = "/api/v1/organizations/{organizationId}/programs/{programId}/activities",
            produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "List activities and assignments for an authorized consultant")
    ResponseEntity<ActivityListResponse> consultantActivities(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID organizationId, @PathVariable UUID programId,
            @RequestParam(defaultValue = "false") boolean includeArchived, HttpServletRequest request) {
        var id = EnrollmentController.requestId(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-ID", id)
                .body(new ActivityListResponse(service.listForConsultant(
                        jwt.getSubject(), organizationId, programId, includeArchived, id)));
    }

    @PostMapping(path = "/api/v1/organizations/{organizationId}/programs/{programId}/activities",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Create an activity and assign it to scheduled session participants",
            description = "Recipients come from the individual session agenda, not from the creation form. "
                    + "Participants scheduled later receive the session activities when their date is saved.")
    @ApiResponse(responseCode = "201", description = "Activity created, with zero or more assignments")
    ResponseEntity<ActivityService.ActivityResponse> create(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID organizationId, @PathVariable UUID programId,
            @Valid @RequestBody CreateActivityRequest input, HttpServletRequest request) {
        var id = EnrollmentController.requestId(request);
        var result = service.create(jwt.getSubject(), organizationId, programId, input.sessionId(), input.title(),
                input.instructions(), input.youtubeUrl(), null, input.position(), Boolean.TRUE.equals(input.privateActivity()), id);
        var location = "/api/v1/organizations/" + organizationId + "/programs/" + programId
                + "/activities/" + result.id();
        return ResponseEntity.created(URI.create(location)).cacheControl(CacheControl.noStore())
                .header("X-Request-ID", id).body(result);
    }

    @GetMapping("/api/v1/organizations/{organizationId}/programs/{programId}/activity-overview")
    ResponseEntity<ActivityListResponse> overview(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID organizationId,
            @PathVariable UUID programId, @RequestParam(defaultValue = "false") boolean definitionsOnly,
            @RequestParam(defaultValue = "false") boolean includeArchived, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new ActivityListResponse(service.overview(
                jwt.getSubject(), organizationId, programId, definitionsOnly, includeArchived, EnrollmentController.requestId(request))));
    }

    @GetMapping("/api/v1/organizations/{organizationId}/programs/{programId}/enrollments/{enrollmentId}/progress")
    ResponseEntity<ActivityService.ParticipantProgress> participantProgress(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID organizationId, @PathVariable UUID programId, @PathVariable UUID enrollmentId,
            HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(service.participantProgress(
                jwt.getSubject(), organizationId, programId, enrollmentId, EnrollmentController.requestId(request)));
    }

    @GetMapping(path = "/api/v1/me/programs/{programId}/activities", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "List activities assigned to the authenticated collaborator in one enrolled program")
    ResponseEntity<AssignedActivityListResponse> assignedActivities(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID programId, HttpServletRequest request) {
        var id = EnrollmentController.requestId(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-ID", id)
                .body(new AssignedActivityListResponse(service.listOwned(jwt.getSubject(), programId, id)));
    }

    @PostMapping(path = "/api/v1/organizations/{organizationId}/programs/{programId}/activities/{activityId}"
            + "/assignments/{assignmentId}/review",
            consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Approve a submitted activity or request changes as an authorized consultant")
    @ApiResponse(responseCode = "200", description = "Assignment moved to COMPLETED or CHANGES_REQUESTED")
    ResponseEntity<ActivityService.AssigneeResponse> review(@AuthenticationPrincipal Jwt jwt,
            @PathVariable UUID organizationId, @PathVariable UUID programId, @PathVariable UUID activityId,
            @PathVariable UUID assignmentId, @Valid @RequestBody ReviewActivityRequest input,
            HttpServletRequest request) {
        var id = EnrollmentController.requestId(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-ID", id)
                .body(service.review(jwt.getSubject(), organizationId, programId, activityId, assignmentId,
                        input.decision(), input.comment(), id));
    }

    record CreateActivityRequest(@NotNull UUID sessionId,
                                 @NotBlank @Size(max = 255) String title,
                                 @NotBlank @Size(max = 10000) String instructions,
                                 @Size(max = 2048) String youtubeUrl,
                                 @Positive int position, Boolean privateActivity) {}
    record ReviewActivityRequest(@NotNull ActivityReviewDecision decision,
                                 @Size(max = 5000) String comment) {}
    record ActivityListResponse(List<ActivityService.ActivityResponse> items) {}
    record AssignedActivityListResponse(List<ActivityService.AssignedActivityResponse> items) {}
}

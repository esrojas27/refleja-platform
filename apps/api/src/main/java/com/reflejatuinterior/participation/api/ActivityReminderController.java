package com.reflejatuinterior.participation.api;

import java.util.UUID;
import com.reflejatuinterior.participation.application.ActivityReminderService;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@SecurityRequirement(name="cognitoAccessToken")
@RequestMapping("/api/v1/organizations/{organizationId}/programs/{programId}/activity-reminders")
class ActivityReminderController {
    private final ActivityReminderService service;
    ActivityReminderController(ActivityReminderService service) { this.service=service; }
    @GetMapping
    ResponseEntity<ActivityReminderService.Overview> preview(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,
            @PathVariable UUID programId,HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-ID",EnrollmentController.requestId(request))
            .body(service.preview(jwt.getSubject(),organizationId,programId));
    }
    @PostMapping("/{enrollmentId}")
    ResponseEntity<ActivityReminderService.Result> send(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,
            @PathVariable UUID programId,@PathVariable UUID enrollmentId,@Valid @RequestBody Send input,HttpServletRequest request) {
        var id=EnrollmentController.requestId(request);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-ID",id)
            .body(service.send(jwt.getSubject(),organizationId,programId,enrollmentId,input.commandId(),input.fingerprint(),id));
    }
    record Send(@NotNull UUID commandId,@NotBlank @Pattern(regexp="[a-f0-9]{64}") String fingerprint,
                @NotNull @AssertTrue Boolean confirmed) {}
}

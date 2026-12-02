package com.reflejatuinterior.participation.api;

import java.util.UUID;
import com.reflejatuinterior.participation.application.WhatsappReminderService;
import com.reflejatuinterior.participation.application.WhatsappReminders;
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
    private final WhatsappReminderService service;
    ActivityReminderController(WhatsappReminderService service) { this.service=service; }
    @GetMapping
    ResponseEntity<WhatsappReminderService.Overview> preview(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,
            @PathVariable UUID programId,@RequestParam(defaultValue="0") int page,HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-ID",EnrollmentController.requestId(request))
            .body(service.preview(jwt.getSubject(),organizationId,programId,page));
    }
    @PostMapping("/{enrollmentId}")
    ResponseEntity<Void> send(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,
            @PathVariable UUID programId,@PathVariable UUID enrollmentId,@Valid @RequestBody Send input,HttpServletRequest request) {
        service.rejectEmail(jwt.getSubject(),organizationId,programId);
        return ResponseEntity.noContent().build();
    }
    record Send(@NotNull UUID commandId,@NotBlank @Pattern(regexp="[a-f0-9]{64}") String fingerprint,
                @NotNull @AssertTrue Boolean confirmed) {}
    @PostMapping("/rounds")
    ResponseEntity<WhatsappReminderService.RoundDetail> create(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,@PathVariable UUID programId,@Valid @RequestBody Create input,HttpServletRequest request){return response(service.create(jwt.getSubject(),organizationId,programId,input.commandId()),request);}
    @GetMapping("/rounds/{roundId}")
    ResponseEntity<WhatsappReminderService.RoundDetail> detail(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,@PathVariable UUID programId,@PathVariable UUID roundId,HttpServletRequest request){return response(service.detail(jwt.getSubject(),organizationId,programId,roundId),request);}
    @PostMapping("/rounds/{roundId}/participants/{enrollmentId}")
    ResponseEntity<WhatsappReminderService.RoundDetail> mark(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,@PathVariable UUID programId,@PathVariable UUID roundId,@PathVariable UUID enrollmentId,@Valid @RequestBody Mark input,HttpServletRequest request){return response(service.mark(jwt.getSubject(),organizationId,programId,roundId,enrollmentId,input.sent(),input.version(),input.commandId()),request);}
    @GetMapping("/rounds/{roundId}/history")
    ResponseEntity<WhatsappReminders.Page<WhatsappReminders.Event>> history(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,@PathVariable UUID programId,@PathVariable UUID roundId,@RequestParam(defaultValue="0") int page,HttpServletRequest request){return response(service.history(jwt.getSubject(),organizationId,programId,roundId,page),request);}
    @GetMapping("/email-history")
    ResponseEntity<WhatsappReminders.Page<WhatsappReminders.EmailEvent>> emails(@AuthenticationPrincipal Jwt jwt,@PathVariable UUID organizationId,@PathVariable UUID programId,@RequestParam(defaultValue="0") int page,HttpServletRequest request){return response(service.emailHistory(jwt.getSubject(),organizationId,programId,page),request);}
    private <T> ResponseEntity<T> response(T body,HttpServletRequest request){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-ID",EnrollmentController.requestId(request)).body(body);}
    record Create(@NotNull UUID commandId) {}
    record Mark(@NotNull UUID commandId,@NotNull Boolean sent,@NotNull @PositiveOrZero Long version) {}
}

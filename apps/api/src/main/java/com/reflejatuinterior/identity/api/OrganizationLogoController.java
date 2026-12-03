package com.reflejatuinterior.identity.api;

import java.util.UUID;
import com.reflejatuinterior.identity.application.OrganizationLogoService;
import com.reflejatuinterior.organization.OrganizationBranding;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
class OrganizationLogoController {
    private final OrganizationLogoService service;
    OrganizationLogoController(OrganizationLogoService service) { this.service=service; }

    @GetMapping("/api/v1/organizations/{org}/logo")
    ResponseEntity<LogoResponse> get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID org) {
        var logo=service.find(jwt.getSubject(), org);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new LogoResponse(logo == null ? null : logo.url()));
    }

    @PutMapping(path="/api/v1/organizations/{org}/logo", consumes=MediaType.MULTIPART_FORM_DATA_VALUE)
    ResponseEntity<LogoResponse> put(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID org, @RequestParam MultipartFile logo) {
        if (logo.getSize() > 2 * 1024 * 1024) throw new OrganizationBranding.InvalidLogo();
        try {
            var result=service.replace(jwt.getSubject(), org, logo.getBytes());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new LogoResponse(result.url()));
        } catch (java.io.IOException invalid) { throw new OrganizationBranding.InvalidLogo(); }
    }
    record LogoResponse(String logoUrl) {}
}

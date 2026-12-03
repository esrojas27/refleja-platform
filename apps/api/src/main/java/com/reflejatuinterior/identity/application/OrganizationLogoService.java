package com.reflejatuinterior.identity.application;

import java.util.UUID;
import com.reflejatuinterior.organization.OrganizationBranding;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OrganizationLogoService {
    private final IdentityContextService contexts;
    private final OrganizationBranding branding;
    public OrganizationLogoService(IdentityContextService contexts, OrganizationBranding branding) { this.contexts=contexts; this.branding=branding; }
    private void authorize(String subject, UUID org) {
        if (!contexts.resolve(subject, org).hasRole(org, "CONSULTANT")) throw new IdentityAccessDeniedException();
    }
    @Transactional(readOnly=true)
    public OrganizationBranding.Logo find(String subject, UUID org) { authorize(subject, org); return branding.find(org).orElse(null); }
    @Transactional
    public OrganizationBranding.Logo replace(String subject, UUID org, byte[] bytes) { authorize(subject, org); return branding.replace(org, bytes); }
}

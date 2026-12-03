package com.reflejatuinterior.organization;

import java.util.Optional;
import java.util.UUID;

/** Organization-owned public branding. Callers authorize the selected organization before writes. */
public interface OrganizationBranding {
    Optional<Logo> find(UUID organizationId);
    Logo replace(UUID organizationId, byte[] image);

    record Logo(String organizationName, String key, String url) {}
    class InvalidLogo extends RuntimeException {}
    class StorageUnavailable extends RuntimeException {}
}

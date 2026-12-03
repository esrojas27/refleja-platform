package com.reflejatuinterior.organization.infrastructure.persistence;

import java.util.Optional;
import java.util.UUID;
import com.reflejatuinterior.organization.OrganizationBranding;
import com.reflejatuinterior.organization.application.OrganizationLogoImage;
import com.reflejatuinterior.organization.application.OrganizationLogoStorage;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
class JdbcOrganizationBranding implements OrganizationBranding {
    private final JdbcTemplate jdbc;
    private final OrganizationLogoStorage storage;
    JdbcOrganizationBranding(JdbcTemplate jdbc, OrganizationLogoStorage storage) { this.jdbc=jdbc; this.storage=storage; }

    @Override @Transactional(readOnly=true)
    public Optional<Logo> find(UUID organizationId) {
        return jdbc.query("select name, logo_s3_key from rti.organizations where id=? and status='ACTIVE' and logo_s3_key is not null",
                (row, index) -> new Logo(row.getString("name"), row.getString("logo_s3_key"), storage.publicUrl(row.getString("logo_s3_key"))), organizationId)
                .stream().findFirst();
    }

    @Override @Transactional
    public Logo replace(UUID organizationId, byte[] bytes) {
        var image = OrganizationLogoImage.read(bytes);
        String name = jdbc.queryForObject("select name from rti.organizations where id=? and status='ACTIVE' for update", String.class, organizationId);
        String key = "logos/" + organizationId + "/" + UUID.randomUUID() + "." + image.extension();
        storage.put(key, image.bytes(), image.contentType());
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    try { storage.delete(key); }
                    catch (RuntimeException failure) { LoggerFactory.getLogger(JdbcOrganizationBranding.class).warn("action=LOGO_ROLLBACK_CLEANUP_FAILED organization={}", organizationId); }
                }
            }
        });
        jdbc.update("update rti.organizations set logo_s3_key=?, updated_at=now(), version=version+1 where id=?", key, organizationId);
        // Immutable former keys stay readable so previously delivered emails retain their images.
        return new Logo(name, key, storage.publicUrl(key));
    }
}

package com.reflejatuinterior.organization.infrastructure.aws;

import com.reflejatuinterior.organization.OrganizationBranding.StorageUnavailable;
import com.reflejatuinterior.organization.application.OrganizationLogoStorage;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;

@Configuration(proxyBeanMethods=false)
class OrganizationLogoConfiguration {
    @Bean OrganizationLogoStorage organizationLogoStorage(
            @Value("${app.organization-logos.bucket:}") String bucket,
            @Value("${app.organization-logos.region:us-east-1}") String region) {
        if (bucket.isBlank()) return new OrganizationLogoStorage() {
            public void put(String key, byte[] bytes, String type) { throw new StorageUnavailable(); }
            public void delete(String key) { throw new StorageUnavailable(); }
            public String publicUrl(String key) { throw new StorageUnavailable(); }
        };
        var s3 = S3Client.builder().region(Region.of(region))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(30)).apiCallAttemptTimeout(Duration.ofSeconds(10)))
                .httpClientBuilder(UrlConnectionHttpClient.builder().connectionTimeout(Duration.ofSeconds(5)).socketTimeout(Duration.ofSeconds(10)))
                .build();
        return new OrganizationLogoStorage() {
            @Override public void close() { s3.close(); }
            private void validate(String key) {
                if (!key.matches("logos/[a-f0-9-]{36}/[a-f0-9-]{36}\\.(png|jpg)")) throw new StorageUnavailable();
            }
            public void put(String key, byte[] bytes, String type) {
                validate(key);
                try { s3.putObject(request -> request.bucket(bucket).key(key).contentType(type).cacheControl("public,max-age=31536000,immutable"), RequestBody.fromBytes(bytes)); }
                catch (RuntimeException failure) { throw new StorageUnavailable(); }
            }
            public void delete(String key) {
                validate(key);
                try { s3.deleteObject(request -> request.bucket(bucket).key(key)); }
                catch (RuntimeException failure) { throw new StorageUnavailable(); }
            }
            public String publicUrl(String key) {
                validate(key);
                return "https://" + bucket + ".s3." + region + ".amazonaws.com/" + key;
            }
        };
    }
}

package com.reflejatuinterior.organization.application;

public interface OrganizationLogoStorage extends AutoCloseable {
    @Override default void close() {}
    void put(String key, byte[] bytes, String contentType);
    void delete(String key);
    String publicUrl(String key);
}

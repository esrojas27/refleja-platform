package com.reflejatuinterior.participation.application;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface ReminderDeliveries {
    record Person(UUID enrollmentId, String email, String name, String phone, String country) {}
    record Attempt(String status, Instant requestedAt) {}
    List<Person> recipients(UUID org, UUID program);
    Attempt latest(UUID org, UUID program, UUID enrollment);
    Attempt find(UUID org, UUID program, UUID enrollment, UUID command);
    /** Call under the program lock. Returns false if another command is in flight. */
    boolean claim(UUID org, UUID program, UUID enrollment, UUID command, UUID actor);
    void finish(UUID org, UUID program, UUID enrollment, UUID command, String status);
}

package com.reflejatuinterior.participation.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WhatsappReminders {
    record Round(UUID id,int number,Instant createdAt,String createdBy,int total,int sent) {}
    record Recipient(UUID enrollmentId,String name,boolean sent,long version,Instant updatedAt,String updatedBy) {}
    record Event(UUID enrollmentId,String name,boolean sent,long version,String actor,Instant recordedAt) {}
    record EmailEvent(String name,String email,String status,String actor,Instant requestedAt) {}
    record Page<T>(List<T> items,int page,int size,long totalElements,int totalPages) {}
    Page<Round> list(UUID org,UUID program,int page);
    Optional<Round> find(UUID org,UUID program,UUID round);
    Optional<Round> findCommand(UUID org,UUID program,UUID command);
    UUID create(UUID org,UUID program,UUID command,UUID actor,String actorLabel,List<ReminderDeliveries.Person> people);
    List<Recipient> recipients(UUID org,UUID program,UUID round);
    void mark(UUID org,UUID program,UUID round,UUID enrollment,boolean sent,long version,UUID command,UUID actor,String actorLabel);
    Page<Event> history(UUID org,UUID program,UUID round,int page);
    Page<EmailEvent> emailHistory(UUID org,UUID program,int page);
    String actorLabel(UUID actor);
}

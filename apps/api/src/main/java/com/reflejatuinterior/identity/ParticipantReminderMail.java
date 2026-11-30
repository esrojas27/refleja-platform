package com.reflejatuinterior.identity;

import java.util.List;
import java.util.UUID;

/** Identity owns the configured mail sender. Call only after authorizing the tenant and recipient. */
public interface ParticipantReminderMail {
    record Item(String kind, UUID id, String title, String sessionName, String detail) {}
    record Message(String email, String name, UUID programId, String programName, List<Item> items) {
        public Message { items = List.copyOf(items); }
    }
    void send(Message message);
    class Unavailable extends RuntimeException {}
    /** A timeout or transport failure cannot establish whether SES accepted the message. */
    class Uncertain extends RuntimeException {}
}

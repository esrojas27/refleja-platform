package com.reflejatuinterior.identity.infrastructure.aws;

import com.reflejatuinterior.identity.ParticipantReminderMail;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.*;

final class AwsParticipantReminderMail implements ParticipantReminderMail, AutoCloseable {
    private final SesV2Client ses;
    private final String sender;
    private final String base;
    AwsParticipantReminderMail(SesV2Client ses, String sender, String base) {
        this.ses = ses; this.sender = sender; this.base = base.replaceAll("/+$", "");
    }
    @Override public void send(ParticipantReminderMail.Message message) {
        try {
            var response = ses.sendEmail(SendEmailRequest.builder().fromEmailAddress(sender)
                .destination(Destination.builder().toAddresses(message.email()).build())
                .content(EmailContent.builder().simple(software.amazon.awssdk.services.sesv2.model.Message.builder()
                    .subject(content("Tus pendientes en Refleja Tu Interior"))
                    .body(Body.builder().text(content(text(message))).html(content(html(message))).build())
                    .build()).build()).build());
            if (response.messageId() == null || response.messageId().isBlank()) throw new Uncertain();
        } catch (SesV2Exception e) {
            if (e.statusCode() >= 500) throw new Uncertain();
            throw new Unavailable();
        } catch (SdkClientException e) { throw new Uncertain(); }
    }
    private static Content content(String value) { return Content.builder().charset("UTF-8").data(value).build(); }
    String link(ParticipantReminderMail.Message message, Item item) {
        return base + "/my-programs/" + message.programId() + "/activities#"
            + ("ACTIVITY".equals(item.kind()) ? "activity-" : "session-closure-") + item.id();
    }
    String text(ParticipantReminderMail.Message message) {
        var out = new StringBuilder("Hola, ").append(message.name()).append(":\n\n")
            .append("Tienes los siguientes pendientes en ").append(message.programName()).append(":\n\n");
        for (var item : message.items()) out.append("• ").append(item.title()).append(" — ")
            .append(item.sessionName()).append("\n").append(item.detail()).append("\n")
            .append(link(message, item)).append("\n\n");
        return out.append("Ingresa con tu cuenta para continuar. Si acabas de enviar alguno, puedes omitir ese pendiente.\n\n")
            .append("¿Necesitas ayuda? marcayconexion@paularojas.com.co\nEquipo Refleja Tu Interior").toString();
    }
    String html(ParticipantReminderMail.Message message) {
        var out = new StringBuilder("<!doctype html><html lang=\"es\"><body style=\"font-family:Arial,sans-serif;color:#222;line-height:1.6;max-width:640px;margin:auto;padding:24px\">")
            .append("<h1 style=\"font-size:24px\">Continúa tu recorrido</h1><p>Hola, ").append(escape(message.name()))
            .append(":</p><p>Tienes los siguientes pendientes en <strong>").append(escape(message.programName())).append("</strong>:</p><ul>");
        for (var item : message.items()) out.append("<li style=\"margin-bottom:20px\"><strong>").append(escape(item.title()))
            .append("</strong><br>").append(escape(item.sessionName())).append("<br>").append(escape(item.detail()))
            .append("<br><a href=\"").append(escape(link(message, item))).append("\">Abrir ")
            .append("ACTIVITY".equals(item.kind()) ? "actividad" : "encuesta de cierre").append("</a></li>");
        return out.append("</ul><p>Ingresa con tu cuenta para continuar. Si acabas de enviar alguno, puedes omitir ese pendiente.</p>")
            .append("<p>¿Necesitas ayuda? <a href=\"mailto:marcayconexion@paularojas.com.co\">marcayconexion@paularojas.com.co</a></p>")
            .append("<p>Equipo Refleja Tu Interior</p></body></html>").toString();
    }
    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
    }
    @Override public void close() { ses.close(); }
}

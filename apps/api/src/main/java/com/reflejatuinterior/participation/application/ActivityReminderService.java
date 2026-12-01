package com.reflejatuinterior.participation.application;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import com.reflejatuinterior.identity.OrganizationAccess;
import com.reflejatuinterior.identity.ParticipantReminderMail;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import com.reflejatuinterior.program.ProgramActivities;
import com.reflejatuinterior.program.ProgramDirectory;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ActivityReminderService {
    private final OrganizationAccess access;
    private final OrganizationTenantContext tenant;
    private final ProgramDirectory programs;
    private final ProgramActivities activities;
    private final ActivityAssignments assignments;
    private final SessionSchedules schedules;
    private final SessionForms closures;
    private final ReminderDeliveries deliveries;
    private final ParticipantReminderMail mail;
    private final TransactionTemplate transactions;
    private final ProgramJourney journey;

    ActivityReminderService(OrganizationAccess access, OrganizationTenantContext tenant, ProgramDirectory programs,
            ProgramActivities activities, ActivityAssignments assignments, SessionSchedules schedules, SessionForms closures,
            ReminderDeliveries deliveries, ParticipantReminderMail mail, PlatformTransactionManager manager,ProgramJourney journey) {
        this.access=access;this.tenant=tenant;this.programs=programs;this.activities=activities;
        this.assignments=assignments;this.schedules=schedules;this.closures=closures;
        this.deliveries=deliveries;this.mail=mail;this.transactions=new TransactionTemplate(manager);
        this.journey=journey;
    }
    public record Preview(UUID enrollmentId,String name,String email,List<ParticipantReminderMail.Item> items,
                          String fingerprint,ReminderDeliveries.Attempt lastAttempt) {}
    public record Overview(String programName,List<Preview> items) {}
    public record Result(UUID enrollmentId,String status) {}
    private record Authorized(OrganizationAccess.Context actor,ProgramDirectory.Summary program) {}
    private record Prepared(ParticipantReminderMail.Message message,String status) {}

    public Overview preview(String subject,UUID org,UUID program) {
        return transactions.execute(tx -> {
            var context=authorize(subject,org,program,false);
            var definitions=activities.list(org,program);
            return new Overview(context.program().name(),deliveries.recipients(org,program).stream()
                .map(person -> preview(org,program,context.program().name(),person,definitions))
                .filter(person -> !person.items().isEmpty()).toList());
        });
    }
    public Result send(String subject,UUID org,UUID program,UUID enrollment,UUID command,String fingerprint,String requestId) {
        // A durable claim precedes the external side effect. Retrying this command never sends twice.
        var prepared=transactions.execute(tx -> {
            var context=authorize(subject,org,program,true);
            var previous=deliveries.find(org,program,enrollment,command);
            if(previous!=null) return new Prepared(null,previous.status());
            var person=deliveries.recipients(org,program).stream().filter(p->p.enrollmentId().equals(enrollment)).findFirst().orElse(null);
            if(person==null) return new Prepared(null,"SKIPPED");
            var message=message(org,program,context.program().name(),person,activities.list(org,program));
            if(message.items().isEmpty() || !fingerprint(message).equals(fingerprint)) return new Prepared(null,"SKIPPED");
            if(!deliveries.claim(org,program,enrollment,command,context.actor().userId())) return new Prepared(null,"REQUESTED");
            return new Prepared(message,null);
        });
        if(prepared.message()==null) return new Result(enrollment,prepared.status());
        String result;
        try { mail.send(prepared.message());result="SENT"; }
        catch(ParticipantReminderMail.Unavailable e) { result="FAILED"; }
        catch(RuntimeException e) { result="UNKNOWN"; }
        final String status=result;
        transactions.executeWithoutResult(tx -> {
            tenant.activate(org);deliveries.finish(org,program,enrollment,command,status);
        });
        LoggerFactory.getLogger(ActivityReminderService.class).info(
            "action=ACTIVITY_REMINDER actor={} organization={} program={} enrollment={} command={} requestId={} result={}",
            subject,org,program,enrollment,command,requestId,status);
        return new Result(enrollment,status);
    }
    private Authorized authorize(String subject,UUID org,UUID program,boolean lock) {
        OrganizationAccess.Context actor;
        try { actor=access.resolve(subject,org); }
        catch(OrganizationAccess.Unavailable e) { throw new ProgramActivities.Missing(); }
        if(!actor.roles().contains("CONSULTANT")) throw new OrganizationAccess.Denied();
        tenant.activate(org);
        var info=(lock?programs.lock(org,program):programs.find(org,program)).orElseThrow(ProgramActivities.Missing::new);
        info.requireActive();return new Authorized(actor,info);
    }
    private Preview preview(UUID org,UUID program,String name,ReminderDeliveries.Person person,List<ProgramActivities.Activity> definitions) {
        var message=message(org,program,name,person,definitions);
        return new Preview(person.enrollmentId(),person.name(),person.email(),message.items(),fingerprint(message),
            deliveries.latest(org,program,person.enrollmentId()));
    }
    private ParticipantReminderMail.Message message(UUID org,UUID program,String name,ReminderDeliveries.Person person,
            List<ProgramActivities.Activity> definitions) {
        var items=new ArrayList<ParticipantReminderMail.Item>();
        var owned=assignments.listOwned(org,program,person.enrollmentId());
        var gates=journey.read(org,program,person.enrollmentId());
        for(var activity:definitions) {
            var assignment=owned.stream().filter(a->a.activityId().equals(activity.id())).findFirst().orElse(null);
            if(assignment==null || !("ASSIGNED".equals(assignment.status()) || "CHANGES_REQUESTED".equals(assignment.status()))) continue;
            if(gates.activity(activity.id()).locked())continue;
            if(closures.isClosed(org,program,activity.sessionId(),person.enrollmentId())) continue;
            String detail="CHANGES_REQUESTED".equals(assignment.status())?"Tienes una corrección pendiente.":"Formulario pendiente de envío.";
            if(assignment.dueDate()!=null) detail+=" Fecha límite: "+assignment.dueDate()+".";
            items.add(new ParticipantReminderMail.Item("ACTIVITY",activity.id(),activity.title(),activity.sessionName(),detail));
        }
        for(var scheduled:schedules.owned(org,program,person.enrollmentId())) {
            var session=scheduled.session();var state=closures.state(org,program,session.id(),person.enrollmentId());
            if(!gates.session(session.id()).locked()&&state.readyToClose()&&!state.completed()&&closures.missing(org,program,session.id()).isEmpty())
                items.add(new ParticipantReminderMail.Item("SESSION_CLOSURE",session.id(),"Encuesta de cierre",session.name(),
                    "Completa la encuesta de cierre para terminar esta sesión al 100%."));
        }
        return new ParticipantReminderMail.Message(person.email(),person.name(),program,name,items);
    }
    private static String fingerprint(ParticipantReminderMail.Message message) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(message.toString().getBytes(StandardCharsets.UTF_8))); }
        catch(NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }
}

package com.reflejatuinterior.participation.application;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import com.reflejatuinterior.identity.OrganizationAccess;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import com.reflejatuinterior.program.ProgramActivities;
import com.reflejatuinterior.program.ProgramContent;
import com.reflejatuinterior.program.ProgramDirectory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WhatsappReminderService {
    private final OrganizationAccess access;
    private final OrganizationTenantContext tenant;
    private final ProgramDirectory programs;
    private final ReminderDeliveries people;
    private final ActivityReminderService eligibility;
    private final WhatsappReminders rounds;
    private final String webBase;
    WhatsappReminderService(OrganizationAccess access,OrganizationTenantContext tenant,ProgramDirectory programs,
            ReminderDeliveries people,ActivityReminderService eligibility,WhatsappReminders rounds,
            @Value("${app.invitations.web-base-url}") String webBase){
        this.access=access;this.tenant=tenant;this.programs=programs;this.people=people;this.eligibility=eligibility;this.rounds=rounds;
        var uri=URI.create(webBase);
        if(!java.util.Set.of("http","https").contains(uri.getScheme())||uri.getHost()==null||uri.getRawQuery()!=null||uri.getRawFragment()!=null||uri.getUserInfo()!=null)throw new IllegalArgumentException("Invalid portal URL");
        this.webBase=webBase.replaceAll("/+$","");
    }
    public record Candidate(UUID enrollmentId,String name,String phone,String phoneIssue) {}
    public record Overview(String programName,boolean canManage,List<Candidate> candidates,WhatsappReminders.Page<WhatsappReminders.Round> rounds) {}
    public record Entry(WhatsappReminders.Recipient recipient,String name,String phone,String phoneIssue,boolean eligible,String message,String whatsappUrl) {}
    public record RoundDetail(WhatsappReminders.Round round,boolean canManage,List<Entry> items) {}
    private record Authorized(OrganizationAccess.Context actor,ProgramDirectory.Summary program) {}
    @Transactional(readOnly=true)
    public Overview preview(String subject,UUID org,UUID program,int page){
        validPage(page);var context=authorize(subject,org,program,false);
        var candidates=active(context)?eligible(subject,org,program):List.<ReminderDeliveries.Person>of();
        return new Overview(context.program().name(),active(context),candidates.stream().map(this::candidate).toList(),rounds.list(org,program,page));
    }
    @Transactional
    public RoundDetail create(String subject,UUID org,UUID program,UUID command){
        var context=authorize(subject,org,program,true);var prior=rounds.findCommand(org,program,command);
        if(prior.isPresent())return detail(subject,context,org,program,prior.get().id());
        var candidates=eligible(subject,org,program);
        if(candidates.isEmpty())throw new ProgramContent.Conflict("REMINDER_NO_RECIPIENTS");
        var id=rounds.create(org,program,command,context.actor().userId(),rounds.actorLabel(context.actor().userId()),candidates);
        return detail(subject,context,org,program,id);
    }
    @Transactional(readOnly=true)
    public RoundDetail detail(String subject,UUID org,UUID program,UUID round){return detail(subject,authorize(subject,org,program,false),org,program,round);}
    private RoundDetail detail(String subject,Authorized context,UUID org,UUID program,UUID round){
        var info=rounds.find(org,program,round).orElseThrow(ProgramActivities.Missing::new);
        var current=people.recipients(org,program).stream().collect(Collectors.toMap(ReminderDeliveries.Person::enrollmentId,Function.identity()));
        var available=active(context)?eligible(subject,org,program).stream().map(ReminderDeliveries.Person::enrollmentId).collect(Collectors.toSet()):java.util.Set.<UUID>of();
        return new RoundDetail(info,active(context),rounds.recipients(org,program,round).stream().map(recipient->{
            var person=current.get(recipient.enrollmentId());var name=person==null?recipient.name():person.name();
            var phone=person==null?new WhatsappReminderPhone.Contact(null,"La participación ya no está activa."):WhatsappReminderPhone.parse(person.phone(),person.country());
            var message="🔔 "+context.program().name()+" | ¡Continúa tu proceso y sigue avanzando en tu desarrollo, "+name+"!\n\nContinúa aquí: "+webBase+"/my-programs/"+program+"/activities";
            boolean eligible=available.contains(recipient.enrollmentId());
            // Avoid wa.me's redirect: it can replace four-byte UTF-8 emoji with U+FFFD.
            var url=eligible&&phone.number()!=null?"https://api.whatsapp.com/send?phone="+phone.number()+"&text="+URLEncoder.encode(message,StandardCharsets.UTF_8):null;
            return new Entry(recipient,name,phone.number(),phone.issue(),eligible,message,url);
        }).toList());
    }
    @Transactional
    public RoundDetail mark(String subject,UUID org,UUID program,UUID round,UUID enrollment,boolean sent,long version,UUID command){
        var context=authorize(subject,org,program,true);
        rounds.mark(org,program,round,enrollment,sent,version,command,context.actor().userId(),rounds.actorLabel(context.actor().userId()));
        return detail(subject,context,org,program,round);
    }
    @Transactional(readOnly=true)
    public WhatsappReminders.Page<WhatsappReminders.Event> history(String subject,UUID org,UUID program,UUID round,int page){
        validPage(page);authorize(subject,org,program,false);rounds.find(org,program,round).orElseThrow(ProgramActivities.Missing::new);
        return rounds.history(org,program,round,page);
    }
    @Transactional(readOnly=true)
    public WhatsappReminders.Page<WhatsappReminders.EmailEvent> emailHistory(String subject,UUID org,UUID program,int page){validPage(page);authorize(subject,org,program,false);return rounds.emailHistory(org,program,page);}
    @Transactional(readOnly=true)
    public void rejectEmail(String subject,UUID org,UUID program){authorize(subject,org,program,false);throw new ProgramContent.Conflict("REMINDERS_USE_WHATSAPP");}
    private Authorized authorize(String subject,UUID org,UUID program,boolean write){
        OrganizationAccess.Context actor;
        try{actor=access.resolve(subject,org);}catch(OrganizationAccess.Unavailable e){throw new ProgramActivities.Missing();}
        if(!actor.roles().contains("CONSULTANT"))throw new OrganizationAccess.Denied();tenant.activate(org);
        var info=(write?programs.lock(org,program):programs.find(org,program)).orElseThrow(ProgramActivities.Missing::new);
        if(write)info.requireActive();return new Authorized(actor,info);
    }
    private boolean active(Authorized context){return "ACTIVE".equals(context.program().status());}
    private List<ReminderDeliveries.Person> eligible(String subject,UUID org,UUID program){
        var ids=eligibility.preview(subject,org,program).items().stream().map(ActivityReminderService.Preview::enrollmentId).collect(Collectors.toSet());
        return people.recipients(org,program).stream().filter(person->ids.contains(person.enrollmentId())).toList();
    }
    private Candidate candidate(ReminderDeliveries.Person person){var phone=WhatsappReminderPhone.parse(person.phone(),person.country());return new Candidate(person.enrollmentId(),person.name(),phone.number(),phone.issue());}
    private void validPage(int page){if(page<0||page>Integer.MAX_VALUE/20)throw new com.reflejatuinterior.participation.domain.InvalidEnrollmentInput("page");}
}

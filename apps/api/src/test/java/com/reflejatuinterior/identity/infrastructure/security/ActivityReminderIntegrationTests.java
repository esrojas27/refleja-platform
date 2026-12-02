package com.reflejatuinterior.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import com.reflejatuinterior.PostgreSqlIntegrationTestSupport;
import com.reflejatuinterior.identity.ParticipantReminderMail;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import com.reflejatuinterior.participation.application.WhatsappReminderService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(CognitoAuthenticationIntegrationTests.JwtTestConfiguration.class)
class ActivityReminderIntegrationTests extends PostgreSqlIntegrationTestSupport {
    final UUID org=UUID.randomUUID(),consultant=UUID.randomUUID(),cm=UUID.randomUUID(),person=UUID.randomUUID(),pm=UUID.randomUUID();
    final UUID program=UUID.randomUUID(),dimension=UUID.randomUUID(),session=UUID.randomUUID(),enrollment=UUID.randomUUID();
    final UUID first=UUID.randomUUID(),second=UUID.randomUUID(),firstAssignment=UUID.randomUUID(),secondAssignment=UUID.randomUUID();
    @Autowired MockMvc mvc; @Autowired JwtEncoder encoder; @Autowired ObjectMapper json;
    @Autowired OrganizationTenantContext tenant; @Autowired PlatformTransactionManager manager;
    @Autowired WhatsappReminderService service;
    @MockitoBean ParticipantReminderMail mail;
    String base(){return "/api/v1/organizations/"+org+"/programs/"+program+"/activity-reminders";}
    void transaction(Runnable action){new TransactionTemplate(manager).executeWithoutResult(tx->{tenant.activate(org);action.run();});}
    @BeforeEach void setup(){
        transaction(()->{
            insertOrganization(org);insertUser(consultant);insertUser(person);
            insertMembership(cm,org,consultant);insertMembership(pm,org,person);
            jdbcTemplate.update("insert into rti.membership_roles values(?,'CONSULTANT')",cm);
            jdbcTemplate.update("insert into rti.membership_roles values(?,'COLLABORATOR')",pm);
            insertProgram(program,org);
            jdbcTemplate.update("update rti.programs set status='ACTIVE' where id=?",program);
            jdbcTemplate.update("update rti.users set first_name='Juan',last_name='Pérez',full_name='Juan Carlos Pérez',phone='3001234567',country='Colombia' where id=?",person);
            jdbcTemplate.update("insert into rti.program_modules(id,organization_id,program_id,name,position,created_at,updated_at,version) values(?,?,?,'Interior',1,now(),now(),0)",dimension,org,program);
            jdbcTemplate.update("insert into rti.program_sessions(id,organization_id,program_id,module_id,name,objective,position,created_at,updated_at,version) values(?,?,?,?,'Sesión inicial','Celebra tu avance',1,now(),now(),0)",session,org,program,dimension);
            jdbcTemplate.update("insert into rti.enrollments(id,organization_id,program_id,participant_membership_id,status,created_at,updated_at,version) values(?,?,?,?,'ACTIVE',now(),now(),0)",enrollment,org,program,pm);
            jdbcTemplate.update("insert into rti.session_schedules(organization_id,program_id,session_id,enrollment_id,scheduled_date) values(?,?,?,?,current_date+1)",org,program,session,enrollment);
            int position=0;
            for(var activity:List.of(first,second)){
                jdbcTemplate.update("insert into rti.program_activities(id,organization_id,program_id,module_id,session_id,title,instructions,position,created_at,updated_at,version) values(?,?,?,?,?,?,'Reflexiona',?,now(),now(),0)",activity,org,program,dimension,session,"Actividad "+(++position),position);
                jdbcTemplate.update("insert into rti.activity_assignments(id,organization_id,program_id,activity_id,enrollment_id,status,due_date,assigned_at,created_at,updated_at,version) values(?,?,?,?,?,'ASSIGNED',current_date+4,now(),now(),now(),0)",activity.equals(first)?firstAssignment:secondAssignment,org,program,activity,enrollment);
                jdbcTemplate.update("insert into rti.activity_evaluations(id,organization_id,program_id,activity_id,title,created_at,updated_at,version) values(?,?,?,?,'Formulario',now(),now(),0)",UUID.randomUUID(),org,program,activity);
            }
            jdbcTemplate.update("insert into rti.activity_evaluations(id,organization_id,program_id,session_id,title,created_at,updated_at,version) values(?,?,?,?,'Cierre',now(),now(),0)",UUID.randomUUID(),org,program,session);
        });
    }
    @AfterEach void cleanupCommittedFixture(){
        // These tests deliberately commit claims to verify cross-request idempotency. Remove only
        // their UUID-scoped fixtures so other test classes can use the shared disposable database.
        var db=migratorJdbcTemplate();
        for(var table:List.of("program_deletions","whatsapp_reminder_events","whatsapp_reminder_recipients","whatsapp_reminder_rounds","activity_reminder_deliveries","activity_evaluation_responses","activity_evaluations",
                "session_schedules","activity_assignments","enrollments","program_activities","program_sessions","program_modules","programs"))
            db.update("delete from rti."+table+" where organization_id=?",org);
        db.update("delete from rti.membership_roles where membership_id in (?,?)",cm,pm);
        db.update("delete from rti.organization_memberships where organization_id=?",org);
        db.update("delete from rti.organizations where id=?",org);
        db.update("delete from rti.users where id in (?,?)",consultant,person);
    }
    JsonNode preview()throws Exception{
        return json.readTree(mvc.perform(get(base()).header("Authorization",token(consultant))).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store")).andReturn().getResponse().getContentAsString());
    }

    JsonNode create(UUID command)throws Exception{
        return json.readTree(mvc.perform(post(base()+"/rounds").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("commandId",command)))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    JsonNode mark(UUID round,boolean sent,long version,UUID command)throws Exception{
        return json.readTree(mvc.perform(post(base()+"/rounds/"+round+"/participants/"+enrollment).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("sent",sent,"version",version,"commandId",command)))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    @Test void createsIdempotentRoundsWithPersonalizedGenericLinksAndNoEmail()throws Exception{
        var candidate=preview().path("candidates").get(0);
        assertThat(candidate.path("phone").asText()).isEqualTo("573001234567");
        var command=UUID.randomUUID();var round=create(command);var id=round.path("round").path("id").asText();
        assertThat(create(command).path("round").path("id").asText()).isEqualTo(id);
        assertThat(preview().path("rounds").path("totalElements").asInt()).isEqualTo(1);
        var item=round.path("items").get(0);
        assertThat(item.path("recipient").path("sent").asBoolean()).isFalse();
        assertThat(item.path("message").asText()).contains("Juan Carlos Pérez","/my-programs/"+program+"/activities").doesNotContain("Actividad 1","Actividad 2","Fecha límite","#activity");
        var message=java.net.URLDecoder.decode(item.path("whatsappUrl").asText(),java.nio.charset.StandardCharsets.UTF_8);
        assertThat(message).contains("https://api.whatsapp.com/send?phone=573001234567&text=🔔","¡Continúa tu proceso y sigue avanzando en tu desarrollo, Juan Carlos Pérez!");
        assertThat(item.path("whatsappUrl").asText()).contains("text=%F0%9F%94%94").doesNotContain("%EF%BF%BD");
        assertThat(create(UUID.randomUUID()).path("round").path("number").asInt()).isEqualTo(2);
        verifyNoInteractions(mail);
    }
    @Test void checklistIsManualPersistentVersionedAndKeepsUndoHistory()throws Exception{
        var round=UUID.fromString(create(UUID.randomUUID()).path("round").path("id").asText());
        var command=UUID.randomUUID();mark(round,true,0,command);
        mark(round,true,0,command);
        var saved=mark(round,false,1,UUID.randomUUID());
        assertThat(saved.path("items").get(0).path("recipient").path("sent").asBoolean()).isFalse();
        assertThat(saved.path("items").get(0).path("recipient").path("version").asInt()).isEqualTo(2);
        var history=json.readTree(mvc.perform(get(base()+"/rounds/"+round+"/history").header("Authorization",token(consultant))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(history.path("totalElements").asInt()).isEqualTo(2);
        assertThat(history.path("items").get(0).path("actor").asText()).isEqualTo(consultant+"@example.test");
        assertThat(history.path("items").get(0).path("sent").asBoolean()).isFalse();
        mvc.perform(post(base()+"/rounds/"+round+"/participants/"+enrollment).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("sent",true,"version",0,"commandId",UUID.randomUUID()))))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REMINDER_CHECKLIST_CHANGED"));
        verifyNoInteractions(mail);
    }
    @Test void preservesEligibilityAndBlocksLinksAfterARecipientLosesAccess()throws Exception{
        transaction(()->jdbcTemplate.update("update rti.activity_assignments set status='SUBMITTED',submitted_at=now() where id=?",firstAssignment));
        assertThat(preview().path("candidates").size()).isEqualTo(1);
        var round=UUID.fromString(create(UUID.randomUUID()).path("round").path("id").asText());
        transaction(()->jdbcTemplate.update("update rti.program_activities set archived=true where id=?",second));
        assertThat(preview().path("candidates").size()).isZero();
        var data=service.detail("cognito-"+consultant,org,program,round);
        assertThat(data.items().getFirst().eligible()).isFalse();
        assertThat(data.items().getFirst().whatsappUrl()).isNull();
        transaction(()->{
            jdbcTemplate.update("update rti.program_activities set archived=false where id=?",second);
            jdbcTemplate.update("update rti.enrollments set status='SUSPENDED',suspended_from_status='ACTIVE' where id=?",enrollment);
        });
        assertThat(preview().path("candidates").size()).isZero();
        assertThat(service.detail("cognito-"+consultant,org,program,round).items().getFirst().whatsappUrl()).isNull();
    }
    @Test void includesTheClosingSurveyOnlyWhenItIsUnlockedAndUnanswered()throws Exception{
        transaction(()->{
            jdbcTemplate.update("update rti.activity_assignments set status='SUBMITTED',submitted_at=now() where organization_id=?",org);
            jdbcTemplate.update("""
                insert into rti.activity_evaluation_responses(id,organization_id,program_id,activity_id,evaluation_id,assignment_id,enrollment_id,completed_at,created_at,updated_at,version)
                select uuidv7(),a.organization_id,a.program_id,a.activity_id,f.id,a.id,a.enrollment_id,now(),now(),now(),0
                from rti.activity_assignments a join rti.activity_evaluations f on f.organization_id=a.organization_id and f.activity_id=a.activity_id where a.organization_id=?
                """,org);
        });
        assertThat(preview().path("candidates").size()).isEqualTo(1);
        create(UUID.randomUUID());
        transaction(()->jdbcTemplate.update("""
            insert into rti.activity_evaluation_responses(id,organization_id,program_id,session_id,evaluation_id,enrollment_id,completed_at,created_at,updated_at,version)
            select uuidv7(),organization_id,program_id,session_id,id,?,now(),now(),now(),0 from rti.activity_evaluations where organization_id=? and session_id=?
            """,enrollment,org,session));
        assertThat(preview().path("candidates").size()).isZero();
    }
    @Test void invalidPhonesStayInChecklistWithNoWhatsappLink()throws Exception{
        transaction(()->jdbcTemplate.update("update rti.users set phone=null where id=?",person));
        var row=create(UUID.randomUUID()).path("items").get(0);
        assertThat(row.path("whatsappUrl").isNull()).isTrue();
        assertThat(row.path("phoneIssue").asText()).contains("No tiene teléfono");
    }
    @Test void retainsEmailHistoryAndRetiresAllReminderEmailSends()throws Exception{
        transaction(()->jdbcTemplate.update("insert into rti.activity_reminder_deliveries(organization_id,program_id,enrollment_id,command_id,actor_id,status) values(?,?,?,?,?,'SENT')",org,program,enrollment,UUID.randomUUID(),consultant));
        mvc.perform(get(base()+"/email-history").header("Authorization",token(consultant))).andExpect(status().isOk())
            .andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].status").value("SENT"));
        mvc.perform(post(base()+"/"+enrollment).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("commandId",UUID.randomUUID(),"fingerprint","a".repeat(64),"confirmed",true))))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("REMINDERS_USE_WHATSAPP"));
        verifyNoInteractions(mail);
    }
    @Test void requiresConsultantAndTenantAndKeepsClosedHistoryReadOnly()throws Exception{
        var round=create(UUID.randomUUID()).path("round").path("id").asText();
        mvc.perform(get(base()).header("Authorization",token(person))).andExpect(status().isForbidden());
        mvc.perform(get(base()+"/rounds/"+round).header("Authorization",token(person))).andExpect(status().isForbidden());
        mvc.perform(post(base()+"/rounds").header("Authorization",token(person)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("commandId",UUID.randomUUID())))).andExpect(status().isForbidden());
        mvc.perform(get(base().replace(org.toString(),UUID.randomUUID().toString()))).andExpect(status().isUnauthorized());
        mvc.perform(get(base().replace(org.toString(),UUID.randomUUID().toString())).header("Authorization",token(consultant))).andExpect(status().isNotFound());
        mvc.perform(get(base()+"/rounds/"+UUID.randomUUID()).header("Authorization",token(consultant))).andExpect(status().isNotFound());
        transaction(()->jdbcTemplate.update("update rti.programs set status='COMPLETED' where id=?",program));
        mvc.perform(get(base()+"/rounds/"+round).header("Authorization",token(consultant))).andExpect(status().isOk()).andExpect(jsonPath("$.canManage").value(false));
        mvc.perform(post(base()+"/rounds").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("commandId",UUID.randomUUID())))).andExpect(status().isConflict());
        verifyNoInteractions(mail);
    }
    @Test void concurrentCreationWithSameCommandProducesOneRound()throws Exception{
        var command=UUID.randomUUID();
        var a=CompletableFuture.supplyAsync(()->service.create("cognito-"+consultant,org,program,command));
        var b=CompletableFuture.supplyAsync(()->service.create("cognito-"+consultant,org,program,command));
        assertThat(a.get(20,TimeUnit.SECONDS).round().id()).isEqualTo(b.get(20,TimeUnit.SECONDS).round().id());
        assertThat(preview().path("rounds").path("totalElements").asInt()).isEqualTo(1);
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"LEADER","COMPANY_ADMIN","COLLABORATOR"})
    void everyChecklistOperationRemainsConsultantOnly(String role)throws Exception{
        var round=create(UUID.randomUUID()).path("round").path("id").asText();
        transaction(()->{jdbcTemplate.update("delete from rti.membership_roles where membership_id=?",cm);jdbcTemplate.update("insert into rti.membership_roles values(?,?)",cm,role);});
        mvc.perform(get(base()+"/rounds/"+round+"/history").header("Authorization",token(consultant))).andExpect(status().isForbidden());
        mvc.perform(get(base()+"/email-history").header("Authorization",token(consultant))).andExpect(status().isForbidden());
        mvc.perform(post(base()+"/rounds/"+round+"/participants/"+enrollment).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("sent",true,"version",0,"commandId",UUID.randomUUID())))).andExpect(status().isForbidden());
        verifyNoInteractions(mail);
    }
    @Test void programDeletionRemovesRoundsAndManualHistory()throws Exception{
        var round=UUID.fromString(create(UUID.randomUUID()).path("round").path("id").asText());mark(round,true,0,UUID.randomUUID());
        var path="/api/v1/organizations/"+org+"/programs/"+program;
        var preview=json.readTree(mvc.perform(get(path+"/deletion-preview").header("Authorization",token(consultant))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(preview.path("counts").path("reminderRounds").asInt()).isEqualTo(1);
        mvc.perform(post(path+"/deletion").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("name",preview.path("program").path("name").asText(),"version",preview.path("program").path("version").asLong(),"previewToken",preview.path("previewToken").asText(),"confirmed",true))))
            .andExpect(status().isOk());
        transaction(()->{for(var table:List.of("whatsapp_reminder_rounds","whatsapp_reminder_recipients","whatsapp_reminder_events"))assertThat(jdbcTemplate.queryForObject("select count(*) from rti."+table+" where organization_id=?",Long.class,org)).isZero();});
    }
    String token(UUID user){
        var now=Instant.now();var claims=JwtClaimsSet.builder().issuer(TEST_COGNITO_ISSUER).subject("cognito-"+user).issuedAt(now).expiresAt(now.plusSeconds(300))
            .claim("token_use","access").claim("client_id",TEST_COGNITO_CLIENT_ID).build();
        return "Bearer "+encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(),claims)).getTokenValue();
    }
}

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
import com.reflejatuinterior.participation.application.ActivityReminderService;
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
    @Autowired ActivityReminderService service;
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
            jdbcTemplate.update("update rti.users set first_name='Juan',last_name='Pérez' where id=?",person);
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
        for(var table:List.of("activity_reminder_deliveries","activity_evaluation_responses","activity_evaluations",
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
    String fingerprint()throws Exception{return preview().path("items").get(0).path("fingerprint").asText();}
    void send(UUID command,String fingerprint,String result)throws Exception{
        mvc.perform(post(base()+"/"+enrollment).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("commandId",command,"fingerprint",fingerprint,"confirmed",true))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.status").value(result));
    }
    @Test void sendsOneOwnSummaryAndRetryDoesNotRepeatTheExternalSideEffect()throws Exception{
        var overview=preview();assertThat(overview.path("items").size()).isEqualTo(1);
        assertThat(overview.path("items").get(0).path("items").size()).isEqualTo(2);
        var command=UUID.randomUUID();var fingerprint=fingerprint();send(command,fingerprint,"SENT");send(command,fingerprint,"SENT");
        var captor=ArgumentCaptor.forClass(ParticipantReminderMail.Message.class);verify(mail,times(1)).send(captor.capture());
        assertThat(captor.getValue().email()).isEqualTo(person+"@example.test");
        assertThat(captor.getValue().name()).isEqualTo("Juan Pérez");assertThat(captor.getValue().items()).hasSize(2);
        assertThat(preview().path("items").get(0).path("lastAttempt").path("status").asText()).isEqualTo("SENT");
        // No cooldown: a new explicit consultant command may send again immediately.
        send(UUID.randomUUID(),fingerprint,"SENT");verify(mail,times(2)).send(any());
    }
    @Test void rechecksPendingWorkAndExcludesArchivedSubmittedAndInactivePeople()throws Exception{
        var old=fingerprint();transaction(()->jdbcTemplate.update("update rti.activity_assignments set status='SUBMITTED',submitted_at=now() where id=?",firstAssignment));
        send(UUID.randomUUID(),old,"SKIPPED");verifyNoInteractions(mail);
        assertThat(preview().path("items").get(0).path("items").size()).isEqualTo(1);
        transaction(()->jdbcTemplate.update("update rti.program_activities set archived=true where id=?",second));
        assertThat(preview().path("items").size()).isZero();
        transaction(()->{jdbcTemplate.update("update rti.program_activities set archived=false where id=?",second);
            jdbcTemplate.update("update rti.enrollments set status='SUSPENDED',suspended_from_status='ACTIVE' where id=?",enrollment);});
        assertThat(preview().path("items").size()).isZero();send(UUID.randomUUID(),old,"SKIPPED");
    }
    @Test void includesOnlyUnlockedUnansweredClosingSurveys()throws Exception{
        transaction(()->{
            jdbcTemplate.update("update rti.activity_assignments set status='SUBMITTED',submitted_at=now() where organization_id=?",org);
            jdbcTemplate.update("""
                insert into rti.activity_evaluation_responses(id,organization_id,program_id,activity_id,evaluation_id,assignment_id,enrollment_id,completed_at,created_at,updated_at,version)
                select uuidv7(),a.organization_id,a.program_id,a.activity_id,f.id,a.id,a.enrollment_id,now(),now(),now(),0
                from rti.activity_assignments a join rti.activity_evaluations f on f.organization_id=a.organization_id and f.activity_id=a.activity_id where a.organization_id=?
                """,org);
        });
        var items=preview().path("items").get(0).path("items");assertThat(items.size()).isEqualTo(1);
        assertThat(items.get(0).path("kind").asText()).isEqualTo("SESSION_CLOSURE");
        send(UUID.randomUUID(),fingerprint(),"SENT");
        transaction(()->jdbcTemplate.update("""
            insert into rti.activity_evaluation_responses(id,organization_id,program_id,session_id,evaluation_id,enrollment_id,completed_at,created_at,updated_at,version)
            select uuidv7(),organization_id,program_id,session_id,id,?,now(),now(),now(),0 from rti.activity_evaluations where organization_id=? and session_id=?
            """,enrollment,org,session));
        assertThat(preview().path("items").size()).isZero();
    }
    @Test void reportsFailuresAndUncertaintyWithoutBlindRetries()throws Exception{
        var fingerprint=fingerprint();var command=UUID.randomUUID();
        doThrow(new ParticipantReminderMail.Unavailable()).when(mail).send(any());
        send(command,fingerprint,"FAILED");send(command,fingerprint,"FAILED");verify(mail,times(1)).send(any());
        doThrow(new ParticipantReminderMail.Uncertain()).when(mail).send(any());
        send(UUID.randomUUID(),fingerprint,"UNKNOWN");
        assertThat(preview().path("items").get(0).path("lastAttempt").path("status").asText()).isEqualTo("UNKNOWN");
    }
    @Test void concurrentCommandsSeeCommittedClaimAndDoNotSendTwice()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        doAnswer(invocation->{entered.countDown();assertThat(release.await(20,TimeUnit.SECONDS)).isTrue();return null;}).when(mail).send(any());
        var command=UUID.randomUUID();var fingerprint=fingerprint();
        var firstSend=CompletableFuture.supplyAsync(()->service.send("cognito-"+consultant,org,program,enrollment,command,fingerprint,"test"));
        try {
            assertThat(entered.await(15,TimeUnit.SECONDS)).isTrue();
            send(command,fingerprint,"REQUESTED");send(UUID.randomUUID(),fingerprint,"REQUESTED");
        }finally{release.countDown();}
        assertThat(firstSend.get(20,TimeUnit.SECONDS).status()).isEqualTo("SENT");verify(mail,times(1)).send(any());
    }
    @Test void requiresConsultantConfirmationAndActiveProgram()throws Exception{
        mvc.perform(get(base())).andExpect(status().isUnauthorized());
        mvc.perform(get(base()).header("Authorization",token(person))).andExpect(status().isForbidden());
        mvc.perform(post(base()+"/"+enrollment).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("commandId",UUID.randomUUID(),"fingerprint",fingerprint(),"confirmed",false))))
            .andExpect(status().isBadRequest());
        mvc.perform(get(base().replace(org.toString(),UUID.randomUUID().toString())).header("Authorization",token(consultant)))
            .andExpect(status().isNotFound());
        transaction(()->jdbcTemplate.update("update rti.programs set status='COMPLETED' where id=?",program));
        mvc.perform(get(base()).header("Authorization",token(consultant))).andExpect(status().isConflict());verifyNoInteractions(mail);
    }
    String token(UUID user){
        var now=Instant.now();var claims=JwtClaimsSet.builder().issuer(TEST_COGNITO_ISSUER).subject("cognito-"+user).issuedAt(now).expiresAt(now.plusSeconds(300))
            .claim("token_use","access").claim("client_id",TEST_COGNITO_CLIENT_ID).build();
        return "Bearer "+encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(),claims)).getTokenValue();
    }
}

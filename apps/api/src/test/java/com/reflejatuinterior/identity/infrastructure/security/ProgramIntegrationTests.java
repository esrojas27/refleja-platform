package com.reflejatuinterior.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.UUID;
import com.reflejatuinterior.PostgreSqlIntegrationTestSupport;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(CognitoAuthenticationIntegrationTests.JwtTestConfiguration.class)
@Transactional
class ProgramIntegrationTests extends PostgreSqlIntegrationTestSupport {
    private final UUID organization = uuid7(0x901), other = uuid7(0x902), user = uuid7(0x903), membership = uuid7(0x904);
    private final UUID program = uuid7(0x905), foreignProgram = uuid7(0x906);
    @Autowired MockMvc mvc;
    @Autowired JwtEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired OrganizationTenantContext tenantContext;
    private String bearer;

    @BeforeEach void setup() {
        insertOrganization(organization); insertOrganization(other); insertUser(user); insertMembership(membership, organization, user);
        role("CONSULTANT"); insertProgram(program, organization); insertProgram(foreignProgram, other);
        bearer = token("cognito-" + user);
    }

    @Test void createsDraftWithUuid7DatesVersionAndReadback() throws Exception {
        var response = create(organization, valid()).andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("Programa"))
                .andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.version").value(0))
                .andExpect(jsonPath("$.organizationId").value(organization.toString())).andExpect(jsonPath("$.startDate").value("2026-09-01"))
                .andExpect(jsonPath("$.endDate").value("2026-12-01")).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().exists("X-Request-ID")).andReturn().getResponse();
        var id = UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
        assertThat(id.version()).isEqualTo(7);
        assertThat(response.getHeader("Location")).isEqualTo(path(organization) + "/" + id);
        assertThat(jdbcTemplate.queryForObject("select status from rti.programs where id=? and organization_id=?", String.class, id, organization)).isEqualTo("DRAFT");
        assertThat(jdbcTemplate.queryForObject("select version from rti.programs where id=?", Long.class, id)).isZero();
        detail(organization, id).andExpect(status().isOk()).andExpect(jsonPath("$.description").value("Descripción"));
        list(organization).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2));
    }

    @Test void cannotInjectOwnershipStatusVersionOrConsultant() throws Exception {
        String input = valid().replace("}", ",\"organizationId\":\"" + other + "\",\"id\":\"" + foreignProgram
                + "\",\"status\":\"ACTIVE\",\"version\":99,\"primaryConsultantMembershipId\":\"" + membership + "\"}");
        var response = create(organization, input).andExpect(status().isCreated()).andExpect(jsonPath("$.status").value("DRAFT"))
                .andExpect(jsonPath("$.version").value(0)).andExpect(jsonPath("$.organizationId").value(organization.toString())).andReturn().getResponse();
        var id = UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
        assertThat(id).isNotEqualTo(foreignProgram);
        assertThat(jdbcTemplate.queryForObject("select primary_consultant_membership_id from rti.programs where id=?", UUID.class, id)).isNull();
    }

    @Test void crossTenantAndUnknownResourcesAreIndistinguishable() throws Exception {
        for (String target : new String[]{path(other) + "/" + foreignProgram, path(organization) + "/" + foreignProgram,
                path(organization) + "/" + uuid7(0x999), path(uuid7(0x998)) + "/" + foreignProgram}) {
            mvc.perform(get(target).header("Authorization", bearer)).andExpect(status().isNotFound())
                    .andExpect(jsonPath("$.code").value("PROGRAM_NOT_FOUND")).andExpect(jsonPath("$.message").value("Program resource not found."));
        }
        list(other).andExpect(status().isNotFound());
        create(other, valid()).andExpect(status().isNotFound());
        tenantContext.activate(other);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.programs where organization_id=?", Long.class, other)).isEqualTo(1);
    }

    @Test void listIsPaginatedDeterministicallyWithoutOtherTenantTotals() throws Exception {
        insertProgram(uuid7(0x910), organization);
        mvc.perform(get(path(organization)).header("Authorization", bearer).param("page", "0").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].id").value(uuid7(0x910).toString()))
                .andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.totalPages").value(2));
        mvc.perform(get(path(organization)).header("Authorization", bearer).param("page", "1").param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(program.toString()));
        mvc.perform(get(path(organization)).header("Authorization", bearer).param("page", "20"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @ParameterizedTest @ValueSource(strings = {"COMPANY_ADMIN", "LEADER"})
    void readOnlyRolesCanReadBasicMetadataButCannotCreate(String role) throws Exception {
        role(role); list(organization).andExpect(status().isOk()); detail(organization, program).andExpect(status().isOk());
        create(organization, valid()).andExpect(status().isForbidden());
    }
    @ParameterizedTest @ValueSource(strings = {"COLLABORATOR", "SUPER_ADMIN", ""})
    void noImplicitPermissionFromUnsupportedRoleOrCognitoClaims(String role) throws Exception {
        role(role); list(organization).andExpect(status().isForbidden()); detail(organization, program).andExpect(status().isForbidden());
        create(organization, valid()).andExpect(status().isForbidden());
    }
    @Test void rolesAreNotCombinedAcrossTenants() throws Exception {
        var second = uuid7(0x911); insertMembership(second, other, user);
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'COMPANY_ADMIN')", second);
        create(other, valid()).andExpect(status().isForbidden());
        detail(other, foreignProgram).andExpect(status().isOk());
        detail(organization, foreignProgram).andExpect(status().isNotFound());
    }
    @ParameterizedTest @ValueSource(strings = {"REVOKED", "SUSPENDED", "PENDING"})
    void membershipRevocationTakesEffectWithSameJwt(String state) throws Exception {
        list(organization).andExpect(status().isOk());
        jdbcTemplate.update("update rti.organization_memberships set status=? where id=?", state, membership);
        list(organization).andExpect(status().isNotFound()); create(organization, valid()).andExpect(status().isNotFound());
    }
    @ParameterizedTest @ValueSource(strings = {"SUSPENDED", "DEACTIVATED"})
    void inactiveOrganizationCannotBeUsed(String state) throws Exception {
        jdbcTemplate.update("update rti.organizations set status=? where id=?", state, organization);
        detail(organization, program).andExpect(status().isNotFound()); create(organization, valid()).andExpect(status().isNotFound());
    }
    @Test void inactiveOrUnknownInternalUsersAreForbidden() throws Exception {
        bearer = token("missing"); list(organization).andExpect(status().isForbidden());
        bearer = token("cognito-" + user); jdbcTemplate.update("update rti.users set status='SUSPENDED' where id=?", user);
        create(organization, valid()).andExpect(status().isForbidden());
    }
    @Test void missingTokenIs401ForAllThreeOperations() throws Exception {
        mvc.perform(get(path(organization))).andExpect(status().isUnauthorized());
        mvc.perform(get(path(organization) + "/" + program)).andExpect(status().isUnauthorized());
        mvc.perform(post(path(organization)).contentType(MediaType.APPLICATION_JSON).content(valid())).andExpect(status().isUnauthorized());
    }
    @ParameterizedTest @ValueSource(strings = {"{}", "{", "{\"name\":\"Test\",\"startDate\":\"2026-12-01\",\"endDate\":\"2026-09-01\"}",
            "{\"name\":\"Test\",\"startDate\":\"2026-02-30\",\"endDate\":\"2026-12-01\"}",
            "{\"name\":\" \",\"startDate\":\"2026-09-01\",\"endDate\":\"2026-12-01\"}"})
    void invalidInputDoesNotWrite(String input) throws Exception {
        create(organization, input).andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        tenantContext.activate(organization);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.programs where organization_id=?", Long.class, organization)).isEqualTo(1);
    }
    @ParameterizedTest @ValueSource(strings = {"size=0", "size=101", "page=-1", "page=invalid", "page=2147483647&size=100"})
    void rejectsInvalidPagination(String query) throws Exception {
        mvc.perform(get(path(organization) + "?" + query).header("Authorization", bearer)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
    }
    @Test void rejectsMalformedUuidAndUnimplementedMutation() throws Exception {
        mvc.perform(get(path(organization) + "/invalid").header("Authorization", bearer)).andExpect(status().isBadRequest());
        mvc.perform(patch(path(organization) + "/" + program).header("Authorization", bearer)).andExpect(status().isForbidden());
    }

    @Test void lifecyclePersistsForwardTransitionsAndRejectsStaleVersions() throws Exception {
        transition(organization, program, "ACTIVE", 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE")).andExpect(jsonPath("$.version").value(1))
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(header().exists("X-Request-ID"));
        transition(organization, program, "COMPLETED", 0).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROGRAM_VERSION_CONFLICT"));
        transition(organization, program, "COMPLETED", 1).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED")).andExpect(jsonPath("$.version").value(2));
        transition(organization, program, "ACTIVE", 2).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("PROGRAM_TRANSITION_NOT_ALLOWED"));
        detail(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test void draftCanBeCancelledWithoutDeletingTheProgram() throws Exception {
        transition(organization, program, "CANCELLED", 0).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED")).andExpect(jsonPath("$.version").value(1));
        list(organization).andExpect(jsonPath("$.totalElements").value(1));
        transition(organization, program, "ACTIVE", 1).andExpect(status().isConflict());
    }

    @ParameterizedTest @ValueSource(strings = {"COMPANY_ADMIN", "LEADER", "COLLABORATOR", "SUPER_ADMIN"})
    void lifecycleIsConsultantOnly(String value) throws Exception {
        role(value);
        transition(organization, program, "ACTIVE", 0).andExpect(status().isForbidden());
    }

    @Test void lifecycleDoesNotRevealForeignOrMissingResources() throws Exception {
        transition(other, foreignProgram, "ACTIVE", 0).andExpect(status().isNotFound());
        transition(organization, foreignProgram, "ACTIVE", 0).andExpect(status().isNotFound());
        transition(organization, uuid7(0x9ff), "ACTIVE", 0).andExpect(status().isNotFound());
        mvc.perform(post(path(organization) + "/" + program + "/status")
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"ACTIVE\",\"version\":0}"))
                .andExpect(status().isUnauthorized());
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "{\"status\":\"ACTIVE\"}",
            "{\"status\":\"ACTIVE\",\"version\":-1}", "{\"status\":\"DRAFT\",\"version\":0}",
            "{\"status\":\"SCHEDULED\",\"version\":0}"})
    void invalidLifecycleRequestCannotWrite(String input) throws Exception {
        mvc.perform(post(path(organization) + "/" + program + "/status").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content(input)).andExpect(status().isBadRequest());
        detail(organization, program).andExpect(jsonPath("$.status").value("DRAFT")).andExpect(jsonPath("$.version").value(0));
    }

    private ResultActions transition(UUID org, UUID id, String target, long version) throws Exception {
        return mvc.perform(post(path(org) + "/" + id + "/status").header("Authorization", bearer)
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + target + "\",\"version\":" + version + "}"));
    }

    @ParameterizedTest @ValueSource(strings={"DRAFT","SCHEDULED","ACTIVE","COMPLETED","CANCELLED"})
    void editsMetadataInEveryStateWithoutChangingTheStateOrOtherPrograms(String state) throws Exception {
        tenantContext.activate(organization);
        jdbcTemplate.update("update rti.programs set status=? where id=?",state,program);
        mvc.perform(put(path(organization)+"/"+program).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Nuevo nombre\",\"description\":\"Nueva descripción\",\"startDate\":\"2026-01-01\",\"endDate\":\"2027-01-01\",\"version\":0,\"status\":\"DRAFT\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Nuevo nombre"))
                .andExpect(jsonPath("$.status").value(state)).andExpect(jsonPath("$.version").value(1));
        mvc.perform(put(path(organization)+"/"+program).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Overwrite\",\"startDate\":\"2026-01-01\",\"endDate\":\"2027-01-01\",\"version\":0}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_VERSION_CONFLICT"));
        tenantContext.activate(other);
        assertThat(jdbcTemplate.queryForObject("select status from rti.programs where id=?",String.class,foreignProgram)).isEqualTo("DRAFT");
    }

    @ParameterizedTest @ValueSource(strings={"COLLABORATOR","LEADER","COMPANY_ADMIN"})
    void programAdministrationIsConsultantOnly(String role) throws Exception {
        var initial=previewData(program);
        role(role);
        preview(program).andExpect(status().isForbidden());
        mvc.perform(put(path(organization)+"/"+program).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Changed\",\"startDate\":\"2026-01-01\",\"endDate\":\"2027-01-01\",\"version\":0}"))
                .andExpect(status().isForbidden());
        remove(program,initial,true).andExpect(status().isForbidden());
    }

    @Test void deletionRequiresConfirmationAndRejectsStalePreviewWithoutRemovingAnything() throws Exception {
        var initial=previewData(program);
        remove(program,initial,false).andExpect(status().isBadRequest());
        var wrong=(tools.jackson.databind.node.ObjectNode)json.readTree(initial).deepCopy(); wrong.put("name","wrong");
        remove(program,json.writeValueAsString(wrong),true).andExpect(status().isConflict());
        jdbcTemplate.update("insert into rti.program_modules(id,organization_id,program_id,name,position,created_at,updated_at,version) values (?,?,?,'New',1,now(),now(),0)",UUID.randomUUID(),organization,program);
        remove(program,initial,true).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_DELETE_PREVIEW_CHANGED"));
        detail(organization,program).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.program_deletions",Long.class)).isZero();
        remove(program,previewData(program),true).andExpect(status().isOk());
        detail(organization,program).andExpect(status().isNotFound());
        remove(program,initial,true).andExpect(status().isNotFound());
    }

    @ParameterizedTest @ValueSource(strings={"DRAFT","SCHEDULED","ACTIVE","COMPLETED","CANCELLED"})
    void deletionWorksInEveryStateAndKeepsOnlyMinimalAudit(String state) throws Exception {
        tenantContext.activate(organization);
        jdbcTemplate.update("update rti.programs set status=? where id=?",state,program);
        var initial=previewData(program);
        remove(program,initial,true).andExpect(status().isOk()).andExpect(jsonPath("$.deleted").value(true))
                .andExpect(header().string("Cache-Control","no-store"));
        assertThat(jdbcTemplate.queryForObject("select actor_id from rti.program_deletions where program_id=?",UUID.class,program)).isEqualTo(user);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.users where id=?",Long.class,user)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.organization_memberships where id=?",Long.class,membership)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForList("select column_name from information_schema.columns where table_schema='rti' and table_name='program_deletions'",String.class))
                .containsExactlyInAnyOrder("organization_id","program_id","actor_id","deleted_at");
        assertThat(jdbcTemplate.queryForObject("select has_table_privilege(current_user,'rti.program_deletions','UPDATE')",Boolean.class)).isFalse();
        assertThat(jdbcTemplate.queryForObject("select has_table_privilege(current_user,'rti.program_deletions','DELETE')",Boolean.class)).isFalse();
    }

    @Test void administrationCannotReachAnotherTenantOrUnauthenticatedUsers() throws Exception {
        preview(foreignProgram).andExpect(status().isNotFound());
        mvc.perform(get(path(organization)+"/"+program+"/deletion-preview")).andExpect(status().isUnauthorized());
        mvc.perform(post(path(organization)+"/"+program+"/deletion").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(put(path(organization)+"/"+program).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isUnauthorized());
        tenantContext.activate(organization);
        assertThat(jdbcTemplate.queryForObject("select rti.delete_program(?,?,?,?,?,?::jsonb)",String.class,other,foreignProgram,user,0,"Program","{}"))
                .isEqualTo("DENIED");
    }

    private ResultActions preview(UUID id) throws Exception {
        return mvc.perform(get(path(organization)+"/"+id+"/deletion-preview").header("Authorization",bearer));
    }

    @Test void deletesAllOwnedDataIncludingSubmittedFormsAndBinaryFilesButPreservesTemplatesAndOtherPrograms() throws Exception {
        tenantContext.activate(organization);
        jdbcTemplate.update("update rti.programs set status='ACTIVE' where id=?",program);
        var kept=UUID.randomUUID(); insertProgram(kept,organization);
        var enrollment=UUID.randomUUID(); var invitation=UUID.randomUUID(); var previous=UUID.randomUUID();
        for(var invite:java.util.List.of(invitation,previous)) jdbcTemplate.update("insert into rti.user_invitations(id,organization_id,user_id,membership_id,invited_by,cognito_username,invited_role,status,delivery_status,created_at,updated_at,version) values(?,?,?,?,?,?,'COLLABORATOR','PENDING','SENT',now(),now(),0)",invite,organization,user,membership,user,"test-user");
        jdbcTemplate.update("insert into rti.enrollments(id,organization_id,program_id,participant_membership_id,status,invitation_id,created_at,updated_at,version) values(?,?,?,?,'ACTIVE',?,now(),now(),0)",enrollment,organization,program,membership,invitation);
        jdbcTemplate.update("insert into rti.enrollments(id,organization_id,program_id,participant_membership_id,status,created_at,updated_at,version) values(?,?,?,?,'ACTIVE',now(),now(),0)",UUID.randomUUID(),organization,kept,membership);
        jdbcTemplate.update("insert into rti.enrollment_changes(id,organization_id,program_id,enrollment_id,membership_id,action,status,previous_roles,roles,previous_invitation_id,invitation_id,actor_id,actor_label,reason,request_id,enrollment_version,recorded_at) values(?,?,?,?,?,'INVITED','ACTIVE','COLLABORATOR','COLLABORATOR',?,?,?,'Consultor','Prueba',?,0,now())",UUID.randomUUID(),organization,program,enrollment,membership,previous,invitation,user,UUID.randomUUID());
        var module=UUID.randomUUID(); var session=UUID.randomUUID(); var activity=UUID.randomUUID(); var assignment=UUID.randomUUID();
        jdbcTemplate.update("insert into rti.program_modules(id,organization_id,program_id,name,position,created_at,updated_at,version) values(?,?,?,'D',1,now(),now(),0)",module,organization,program);
        jdbcTemplate.update("insert into rti.program_sessions(id,organization_id,program_id,module_id,name,position,created_at,updated_at,version) values(?,?,?,?,'S',1,now(),now(),0)",session,organization,program,module);
        jdbcTemplate.update("insert into rti.program_activities(id,organization_id,program_id,module_id,session_id,title,instructions,position,created_at,updated_at,version) values(?,?,?,?,?,'A','Instrucciones',1,now(),now(),0)",activity,organization,program,module,session);
        jdbcTemplate.update("insert into rti.activity_assignments(id,organization_id,program_id,activity_id,enrollment_id,status,assigned_at,submitted_at,created_at,updated_at,version) values(?,?,?,?,?,'SUBMITTED',now(),now(),now(),now(),0)",assignment,organization,program,activity,enrollment);
        for(boolean closing:java.util.List.of(false,true)) {
            var evaluation=UUID.randomUUID(); var question=UUID.randomUUID(); var response=UUID.randomUUID();
            jdbcTemplate.update("insert into rti.activity_evaluations(id,organization_id,program_id,activity_id,session_id,title,created_at,updated_at,version) values(?,?,?,?,?,'F',now(),now(),0)",evaluation,organization,program,closing?null:activity,closing?session:null);
            jdbcTemplate.update("insert into rti.activity_evaluation_questions(id,organization_id,program_id,evaluation_id,prompt,question_type,position,created_at,updated_at,version) values(?,?,?,?,'Q','OPEN_TEXT',1,now(),now(),0)",question,organization,program,evaluation);
            jdbcTemplate.update("insert into rti.activity_evaluation_responses(id,organization_id,program_id,activity_id,session_id,evaluation_id,assignment_id,enrollment_id,completed_at,created_at,updated_at,version) values(?,?,?,?,?,?,?,?,now(),now(),now(),0)",response,organization,program,closing?null:activity,closing?session:null,evaluation,closing?null:assignment,enrollment);
            jdbcTemplate.update("insert into rti.activity_evaluation_answers(id,organization_id,program_id,response_id,question_id,answer_value,position,created_at,updated_at,version) values(?,?,?,?,?,'Respuesta',1,now(),now(),0)",UUID.randomUUID(),organization,program,response,question);
            jdbcTemplate.update("insert into rti.activity_form_response_revisions(organization_id,program_id,response_id,response_version,completed_at,answers) values(?,?,?,0,now(),'[]')",organization,program,response);
            jdbcTemplate.update("insert into rti.activity_answer_images(id,organization_id,program_id,response_id,content_type,image_bytes) values(?,?,?,?,'image/png',?)",UUID.randomUUID(),organization,program,response,new byte[]{1,2,3});
        }
        jdbcTemplate.update("insert into rti.activity_notifications(organization_id,program_id,assignment_id,recipient_membership_id,kind,source_version) values(?,?,?,?,'SUBMISSION_RECEIVED',0)",organization,program,assignment,membership);
        jdbcTemplate.update("insert into rti.session_schedules(organization_id,program_id,session_id,enrollment_id,scheduled_date) values(?,?,?,?,'2027-01-05')",organization,program,session,enrollment);
        var revision=UUID.randomUUID();
        jdbcTemplate.update("insert into rti.session_schedule_history(id,organization_id,program_id,session_id,enrollment_id,scheduled_date,version,actor_id,actor_label,reason,source) values(?,?,?,?,?,'2027-01-05',0,?,'Consultor','Fecha','ASSIGNED')",revision,organization,program,session,enrollment,user);
        jdbcTemplate.update("insert into rti.session_schedule_notifications(organization_id,revision_id,recipient_membership_id) values(?,?,?)",organization,revision,membership);
        jdbcTemplate.update("insert into rti.session_closure_acknowledgements(organization_id,program_id,session_id,enrollment_id) values(?,?,?,?)",organization,program,session,enrollment);
        var profile=UUID.randomUUID();
        jdbcTemplate.update("insert into rti.program_participant_disc_profiles(id,organization_id,program_id,enrollment_id,dominant_percent,influential_percent,serene_percent,conscientious_percent,created_by,updated_by,created_at,updated_at,version) values(?,?,?,?,20,40,60,80,?,?,now(),now(),0)",profile,organization,program,enrollment,user,user);
        jdbcTemplate.update("insert into rti.program_participant_disc_profile_revisions(id,profile_id,organization_id,program_id,enrollment_id,dominant_percent,influential_percent,serene_percent,conscientious_percent,action,actor_id,profile_version,recorded_at) values(?,?,?,?,?,20,40,60,80,'CREATED',?,0,now())",UUID.randomUUID(),profile,organization,program,enrollment,user);
        for(int i=1;i<=2;i++) jdbcTemplate.update("insert into rti.participant_files(id,organization_id,program_id,enrollment_id,slot,title,content_type,file_bytes,created_by,document_type,document_version) values(?,?,?,?,?,'DISC','application/pdf',?,?,'DISC',?)",UUID.randomUUID(),organization,program,enrollment,i,new byte[]{1,2,3},user,i);
        jdbcTemplate.update("insert into rti.activity_reminder_deliveries(organization_id,program_id,enrollment_id,command_id,actor_id,status) values(?,?,?,?,?,'SENT')",organization,program,enrollment,UUID.randomUUID(),user);
        var template=UUID.randomUUID(); var formTemplate=UUID.randomUUID();
        jdbcTemplate.update("insert into rti.program_templates(id,source_organization_id,source_program_id,created_by_user_id,name,snapshot,created_at,updated_at,version) values(?,?,?,?,?,'snapshot independiente',now(),now(),0)",template,organization,program,user,"Programa "+template);
        jdbcTemplate.update("insert into rti.questionnaire_templates(id,source_organization_id,source_program_id,source_evaluation_id,created_by_user_id,name,snapshot) values(?,?,?,?,?,?,'{}')",formTemplate,organization,program,UUID.randomUUID(),user,"Formulario "+formTemplate);
        var preview=previewData(program);
        var counts=json.readTree(preview).get("counts");
        assertThat(counts.get("submissions").asLong()).isEqualTo(2);
        assertThat(counts.get("files").asLong()).isEqualTo(2);
        assertThat(counts.get("invitations").asLong()).isEqualTo(2);
        remove(program,preview,true).andExpect(status().isOk());
        var tables=jdbcTemplate.queryForList("select table_name from information_schema.columns where table_schema='rti' and column_name='program_id' and table_name<>'program_deletions'",String.class);
        for(var table:tables) assertThat(jdbcTemplate.queryForObject("select count(*) from rti."+table+" where organization_id=? and program_id=?",Long.class,organization,program)).as(table).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.session_schedule_notifications where revision_id=?",Long.class,revision)).isZero();
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.user_invitations where id in (?,?)",Long.class,invitation,previous)).isZero();
        assertThat(jdbcTemplate.queryForObject("select snapshot from rti.program_templates where id=?",String.class,template)).isEqualTo("snapshot independiente");
        assertThat(jdbcTemplate.queryForObject("select snapshot::text from rti.questionnaire_templates where id=?",String.class,formTemplate)).isEqualTo("{}");
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.enrollments where program_id=?",Long.class,kept)).isEqualTo(1);
        detail(organization,kept).andExpect(status().isOk());
        tenantContext.activate(other);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.programs where id=?",Long.class,foreignProgram)).isEqualTo(1);
    }
    private String previewData(UUID id) throws Exception {
        return preview(id).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }
    private ResultActions remove(UUID id,String preview,boolean confirmed) throws Exception {
        var value=json.readTree(preview);
        var p=value.path("program");
        var body=java.util.Map.of("name",value.has("name")?value.get("name").asString():p.path("name").asString(""),
                "version",p.path("version").asLong(0),"previewToken",value.path("previewToken").asString("0".repeat(64)),"confirmed",confirmed);
        return mvc.perform(post(path(organization)+"/"+id+"/deletion").header("Authorization",bearer)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body)));
    }

    private void role(String value) {
        jdbcTemplate.update("delete from rti.membership_roles where membership_id=?", membership);
        if (!value.isEmpty()) jdbcTemplate.update("insert into rti.membership_roles values (?, ?)", membership, value);
    }
    private String path(UUID org) { return "/api/v1/organizations/" + org + "/programs"; }
    private ResultActions list(UUID org) throws Exception { return mvc.perform(get(path(org)).header("Authorization", bearer)); }
    private ResultActions detail(UUID org, UUID id) throws Exception { return mvc.perform(get(path(org) + "/" + id).header("Authorization", bearer)); }
    private ResultActions create(UUID org, String body) throws Exception { return mvc.perform(post(path(org)).header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON).content(body)); }
    private String valid() { return "{\"name\":\" Programa \",\"description\":\"Descripción\",\"startDate\":\"2026-09-01\",\"endDate\":\"2026-12-01\"}"; }
    private String token(String subject) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(TEST_COGNITO_ISSUER).subject(subject).issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("token_use", "access").claim("client_id", TEST_COGNITO_CLIENT_ID)
                .claim("cognito:groups", java.util.List.of("CONSULTANT", "SUPER_ADMIN")).claim("custom:organizationId", other.toString()).build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();
    }
}

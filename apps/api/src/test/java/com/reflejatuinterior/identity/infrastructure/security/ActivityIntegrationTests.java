package com.reflejatuinterior.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import java.time.Instant;
import java.util.UUID;
import com.reflejatuinterior.PostgreSqlIntegrationTestSupport;
import com.reflejatuinterior.organization.OrganizationTenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@AutoConfigureMockMvc
@Import(CognitoAuthenticationIntegrationTests.JwtTestConfiguration.class)
@Transactional
class ActivityIntegrationTests extends PostgreSqlIntegrationTestSupport {
    private final UUID organization = uuid7(0xd01), consultant = uuid7(0xd02), consultantMembership = uuid7(0xd03);
    private final UUID collaborator = uuid7(0xd04), collaboratorMembership = uuid7(0xd05), enrollment = uuid7(0xd06);
    private final UUID otherCollaborator = uuid7(0xd07), otherMembership = uuid7(0xd08), otherEnrollment = uuid7(0xd09);
    private final UUID program = uuid7(0xd0a), module = uuid7(0xd0b), session = uuid7(0xd0c);
    @Autowired MockMvc mvc;
    @Autowired JwtEncoder encoder;
    @Autowired ObjectMapper json;
    @Autowired OrganizationTenantContext tenantContext;
    @Autowired jakarta.persistence.EntityManager entityManager;
    @Autowired com.reflejatuinterior.participation.application.Notifications notifications;

    @BeforeEach void setup(org.junit.jupiter.api.TestInfo test) {
        insertOrganization(organization);
        insertUser(consultant); insertUser(collaborator); insertUser(otherCollaborator);
        insertMembership(consultantMembership, organization, consultant);
        insertMembership(collaboratorMembership, organization, collaborator);
        insertMembership(otherMembership, organization, otherCollaborator);
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'CONSULTANT')", consultantMembership);
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'COLLABORATOR')", collaboratorMembership);
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'COLLABORATOR')", otherMembership);
        insertProgram(program, organization);
        tenantContext.activate(organization);
        jdbcTemplate.update("update rti.programs set status='ACTIVE' where id=? and organization_id=?", program, organization);
        jdbcTemplate.update("""
                insert into rti.program_modules
                    (id, organization_id, program_id, name, position, created_at, updated_at, version)
                values (?, ?, ?, 'Fundamentos', 1, now(), now(), 0)
                """, module, organization, program);
        jdbcTemplate.update("""
                insert into rti.program_sessions
                    (id, organization_id, program_id, module_id, name, scheduled_date, position,
                     created_at, updated_at, version)
                values (?, ?, ?, ?, 'Sesión inicial', '2026-10-01', 1, now(), now(), 0)
                """, session, organization, program, module);
        jdbcTemplate.update("""
                insert into rti.enrollments
                    (id, organization_id, program_id, participant_membership_id, status,
                     created_at, updated_at, version)
                values (?, ?, ?, ?, 'ACTIVE', now(), now(), 0),
                       (?, ?, ?, ?, 'ACTIVE', now(), now(), 0)
                """, enrollment, organization, program, collaboratorMembership,
                otherEnrollment, organization, program, otherMembership);
        var testName=test.getTestMethod().orElseThrow().getName();
        boolean unscheduled=testName.startsWith("sessionAgenda")||java.util.Set.of("deletesUnassignedSubtreeIncludingItsSurvey",
                "consultantCreatesProgramContentBeforeAnyParticipantIsScheduled","duplicateUsesOnlyScheduledCollaboratorsAndDoesNotExposeOtherOrganizations").contains(testName);
        if(!unscheduled) {
            jdbcTemplate.update("INSERT INTO rti.session_schedules(organization_id,program_id,session_id,enrollment_id,scheduled_date) VALUES(?,?,?,?,'2026-10-05')",organization,program,session,enrollment);
            if(!testName.equals("consultantCreatesAndAssignsOnlyToScheduledCollaborators"))
                jdbcTemplate.update("INSERT INTO rti.session_schedules(organization_id,program_id,session_id,enrollment_id,scheduled_date) VALUES(?,?,?,?,'2026-10-05')",organization,program,session,otherEnrollment);
        }
    }

    @Test void tablePersistsTwoHundredCellsAndExportsTheirCoordinates() throws Exception {
        var activity = createAdminActivity(true, 1);
        var options = new java.util.ArrayList<String>(java.util.List.of("TABLE_V1:20:10", "Ámbito"));
        for (int c=1;c<=10;c++) options.add("Columna " + c);
        for (int r=1;r<=20;r++) options.add("Fila " + r);
        var definition = java.util.Map.of("title","Plan de acción","questions",java.util.List.of(
                java.util.Map.of("prompt","Mi plan","type","TABLE","position",1,"options",options)));
        var created = mvc.perform(post(evaluationPath(activity)).header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(definition)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var question = json.readTree(created.getContentAsString()).path("questions").get(0).path("id").asText();
        var values = new java.util.ArrayList<>(java.util.Collections.nCopies(200, "Respuesta repetida"));
        values.set(199, "Última celda");
        var input = java.util.Map.of("version",0,"answers",java.util.List.of(java.util.Map.of("questionId",question,"values",values)));
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(otherCollaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("version",0,"answers",java.util.List.of(
                    java.util.Map.of("questionId",question,"values",java.util.List.of("Incompleta")))))))
                .andExpect(status().isBadRequest());
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(input))).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].survey.questions[0].options[0]").value("TABLE_V1:20:10"))
                .andExpect(jsonPath("$.items[0].answers[0].values.length()").value(200));
        var csv = mvc.perform(get(resultsPath()+"/export").header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("Fila 20 / Columna 10","Última celda","Fila 1 / Columna 1","Respuesta repetida");
        mvc.perform(get(resultsPath()).header("Authorization",token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.surveys[0].questions[0].options[0]").value("TABLE_V1:20:10"))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution.length()").value(0));
        assertThat(jdbcTemplate.queryForObject("select rti.valid_question_options('TABLE',ARRAY['TABLE_V1:1:1','Ámbito','Columna','Fila'])",Boolean.class)).isTrue();
        assertThat(jdbcTemplate.queryForObject("select rti.valid_question_options('TABLE',ARRAY['TABLE_V1:21:1','Ámbito','Columna','Fila'])",Boolean.class)).isFalse();
    }

    @Test void sessionObjectiveRemainsEditableInClosedProgramsWithVersionAndAccessChecks() throws Exception {
        var activity = createAdminActivity(true, 1);
        createAdminSurvey(activity);
        jdbcTemplate.update("update rti.program_sessions set objective='Cierre original' where id=?", session);
        entityManager.clear();
        mvc.perform(put(adminPath("sessions", session) + "/objective").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"sessionObjective\":\"Intrusión\"}"))
                .andExpect(status().isForbidden());
        mvc.perform(put(adminPath("sessions", UUID.randomUUID()) + "/objective").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"sessionObjective\":\"Objetivo\"}"))
                .andExpect(status().isNotFound());
        jdbcTemplate.update("update rti.programs set status='COMPLETED',activated_at=now() where id=?", program);
        mvc.perform(put(adminPath("sessions", session) + "/objective").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"sessionObjective\":\" Reconocer fortalezas \"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].sessionObjective").value("Reconocer fortalezas"));
        mvc.perform(get("/api/v1/me/programs/" + program + "/sessions").header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$[0].session.sessionObjective").value("Reconocer fortalezas"));
        mvc.perform(put(adminPath("sessions", session) + "/objective").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"sessionObjective\":\"Cambio obsoleto\"}"))
                .andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject("select objective from rti.program_sessions where id=?", String.class, session))
                .isEqualTo("Cierre original");
        mvc.perform(put(adminPath("sessions", session) + "/objective").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1,\"sessionObjective\":\"\"}"))
                .andExpect(status().isNoContent());
        assertThat(jdbcTemplate.queryForObject("select session_objective from rti.program_sessions where id=?", String.class, session)).isNull();
    }

    @Test void consultantCreatesAndAssignsOnlyToScheduledCollaborators() throws Exception {
        var createdResponse = mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isCreated()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.title").value("Reflexión inicial"))
                .andExpect(jsonPath("$.instructions").value("Describe tu punto de partida."))
                .andExpect(jsonPath("$.youtubeUrl").value("https://youtu.be/dQw4w9WgXcQ"))
                .andExpect(jsonPath("$.sessionId").value(session.toString()))
                .andExpect(jsonPath("$.dimensionName").value("Fundamentos"))
                .andExpect(jsonPath("$.sessionName").value("Sesión inicial"))
                .andExpect(jsonPath("$.assignees[0].enrollmentId").value(enrollment.toString()))
                .andReturn().getResponse();
        var activityId = UUID.fromString(json.readTree(createdResponse.getContentAsString()).path("id").asText());
        assertThat(activityId.version()).isEqualTo(7);

        mvc.perform(get(consultantPath()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(activityId.toString()));
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(activityId.toString()))
                .andExpect(jsonPath("$.items[0].dimensionName").value("Fundamentos"))
                .andExpect(jsonPath("$.items[0].sessionName").value("Sesión inicial"))
                .andExpect(jsonPath("$.items[0].youtubeUrl").value("https://youtu.be/dQw4w9WgXcQ"))
                .andExpect(jsonPath("$.items[0].assignees").doesNotExist());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(otherCollaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());

        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.program_activities where id=?", Long.class, activityId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=?", Long.class, activityId)).isEqualTo(1);
    }

    @Test void creationIsAtomicAndRequiresAConsultantAndValidInput() throws Exception {
        mvc.perform(post(consultantPath()).header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(body()))
                .andExpect(status().isForbidden());
        mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sessionId\":\"" + session + "\",\"title\":\" \",\"instructions\":\"\","
                        + "\"position\":0}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body().replace("https://youtu.be/dQw4w9WgXcQ", "https://example.com/video")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("youtubeUrl"));
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.program_activities", Long.class)).isZero();
    }

    @Test void consultantAssignsEveryoneAndReviewsCollaboratorSubmissions() throws Exception {
        var created = mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(allBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assignees.length()").value(2))
                .andExpect(jsonPath("$.assignees[0].status").value("ASSIGNED"))
                .andReturn().getResponse();
        var tree = json.readTree(created.getContentAsString());
        var activityId = UUID.fromString(tree.path("id").asText());
        var assignmentId = UUID.fromString(tree.path("assignees").get(0).path("assignmentId").asText());
        var firstEnrollmentId = UUID.fromString(tree.path("assignees").get(0).path("enrollmentId").asText());
        var firstCollaborator = firstEnrollmentId.equals(enrollment) ? collaborator : otherCollaborator;

        mvc.perform(post(collaboratorPath() + "/" + activityId + "/submission")
                .header("Authorization", token(firstCollaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(deliverableBody(activityId,firstCollaborator,"Mi reflexión final.")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        mvc.perform(post(collaboratorPath() + "/" + activityId + "/submission")
                .header("Authorization", token(firstCollaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(deliverableBody(activityId,firstCollaborator,"Duplicada")))
                .andExpect(status().isConflict());

        mvc.perform(post(reviewPath(activityId, assignmentId)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"REQUEST_CHANGES\",\"comment\":\"  Agrega un ejemplo.  \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CHANGES_REQUESTED"))
                .andExpect(jsonPath("$.reviewComment").value("Agrega un ejemplo."));

        mvc.perform(post(collaboratorPath() + "/" + activityId + "/submission")
                .header("Authorization", token(firstCollaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(deliverableBody(activityId,firstCollaborator,"Reflexión con ejemplo.")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.reviewComment").doesNotExist());

        mvc.perform(post(reviewPath(activityId, assignmentId)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"decision\":\"APPROVE\",\"comment\":\"Buen trabajo.\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));

        mvc.perform(get(collaboratorPath()).header("Authorization", token(firstCollaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].assignmentStatus").value("COMPLETED"))
                .andExpect(jsonPath("$.items[0].answers[0].values[0]").value("Reflexión con ejemplo."));
    }

    @Test void consultantCreatesProgramContentBeforeAnyParticipantIsScheduled() throws Exception {
        jdbcTemplate.update("update rti.enrollments set status='INVITED' where program_id=?", program);

        var created = mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(allBody()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.title").value("Reflexión general"))
                .andExpect(jsonPath("$.assignees").isEmpty())
                .andReturn().getResponse();
        var activityId = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());

        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from rti.program_activities where id=?", Long.class, activityId)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject(
                "select count(*) from rti.activity_assignments where activity_id=?", Long.class, activityId)).isZero();
    }

    @Test void consultantCreatesAndListsAnEvaluationWithEverySupportedQuestionType() throws Exception {
        var activity=createAdminActivity(true,1);var survey=createResultsSurvey(activity);
        mvc.perform(get(evaluationsPath()).header("Authorization",token(consultant))).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].questions.length()").value(4));
        mvc.perform(get(evaluationsPath()).header("Authorization",token(collaborator))).andExpect(status().isForbidden());
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
            .content(surveyResponseBody(survey))).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].assignmentStatus").value("SUBMITTED")).andExpect(jsonPath("$.items[0].completionPercentage").value(100))
            .andExpect(jsonPath("$.items[0].sessionProgressPercentage").value(80.0));
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
            .content(surveyResponseBody(survey))).andExpect(status().isConflict());
    }

    @Test void storesImageAndThreeWordsAndRestrictsImageAccessToTheOwnerAndConsultant() throws Exception {
        var activity = createAdminActivity(true, 1);
        var definition = mvc.perform(post(evaluationPath(activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"title":"Actividad con foto","questions":[
                    {"prompt":"Foto","type":"IMAGE","position":1},
                    {"prompt":"Palabras","type":"MULTIPLE_CHOICE_WORDS","position":2,"options":["Una","Dos","Tres"]}
                ]}
                """)).andExpect(status().isCreated()).andReturn();
        var questions = json.readTree(definition.getResponse().getContentAsString()).path("questions");
        var imageQuestion = questions.get(0).path("id").asText();
        var wordsQuestion = questions.get(1).path("id").asText();
        var picture = new java.awt.image.BufferedImage(1, 1, java.awt.image.BufferedImage.TYPE_INT_RGB);
        var output = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(picture, "png", output);
        var bytes = output.toByteArray();
        var metadata = """
                {"version":0,"answers":[{"questionId":"%s","values":[]},
                {"questionId":"%s","values":["Una","Dos","Tres"]}]}
                """.formatted(imageQuestion, wordsQuestion);
        var submitted = mvc.perform(multipart(surveyResponsePath(activity))
                .file(new org.springframework.mock.web.MockMultipartFile("submission", "submission.json",
                        "application/json", metadata.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .file(new org.springframework.mock.web.MockMultipartFile(imageQuestion, "photo.png", "image/png", bytes))
                .header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andReturn();
        var stored = json.readTree(submitted.getResponse().getContentAsString()).path("answers");
        var firstIsImage = stored.get(0).path("questionId").asText().equals(imageQuestion);
        var imageId = stored.get(firstIsImage ? 0 : 1).path("values").get(0).asText();
        assertThat(stored.get(firstIsImage ? 1 : 0).path("values").size()).isEqualTo(3);
        var own = "/api/v1/me/programs/" + program + "/activity-images/" + imageId;
        var review = "/api/v1/organizations/" + organization + "/programs/" + program + "/activity-images/" + imageId;
        mvc.perform(get(own).header("Authorization", token(collaborator))).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_PNG)).andExpect(content().bytes(bytes));
        mvc.perform(get(review).header("Authorization", token(consultant))).andExpect(status().isOk())
                .andExpect(content().bytes(bytes));
        mvc.perform(get(own).header("Authorization", token(otherCollaborator))).andExpect(status().isNotFound());
        mvc.perform(get(review).header("Authorization", token(otherCollaborator))).andExpect(status().isForbidden());
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'COMPANY_ADMIN')", otherMembership);
        var progress = agendaBase() + "/enrollments/" + enrollment + "/progress";
        mvc.perform(get(progress).header("Authorization", token(otherCollaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].restricted").value(false))
                .andExpect(jsonPath("$.items[0].delivery.answers[0].values[0]").value(imageId));
        mvc.perform(get(review).header("Authorization", token(otherCollaborator))).andExpect(status().isOk());
        var version = jdbcTemplate.queryForObject("select version from rti.program_activities where id=?", Long.class, activity);
        var edit = json.writeValueAsString(java.util.Map.of("version", version, "title",
                jdbcTemplate.queryForObject("select title from rti.program_activities where id=?", String.class, activity),
                "instructions", jdbcTemplate.queryForObject("select instructions from rti.program_activities where id=?", String.class, activity), "privateActivity", true));
        mvc.perform(put(adminPath("activities", activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(edit)).andExpect(status().isNoContent());
        mvc.perform(get(progress).header("Authorization", token(otherCollaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].restricted").value(true))
                .andExpect(jsonPath("$.items[0].delivery").isEmpty());
        mvc.perform(get(review).header("Authorization", token(otherCollaborator))).andExpect(status().isNotFound());
        mvc.perform(get(consultantPath()).header("Authorization", token(otherCollaborator))).andExpect(status().isForbidden());
        mvc.perform(get(agendaBase() + "/activity-overview").header("Authorization", token(otherCollaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].assignees.length()").value(2))
                .andExpect(jsonPath("$.items[0].assignees[0].answers").isEmpty());
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'CONSULTANT')", otherMembership);
        mvc.perform(get(review).header("Authorization", token(otherCollaborator))).andExpect(status().isOk());
    }

    @Test void draftHidesAssignedContentAndRefusesCollaboratorWrites() throws Exception {
        jdbcTemplate.update("update rti.programs set status='DRAFT' where id=? and organization_id=?", program, organization);
        var created = mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isCreated())
                .andReturn().getResponse();
        var id = UUID.fromString(json.readTree(created.getContentAsString()).path("id").asText());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post(collaboratorPath() + "/" + id + "/submission").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(id,collaborator,"No debe guardarse")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_NOT_ACTIVE"));
        mvc.perform(post(surveyResponsePath(id)).header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"answers\":[{\"questionId\":\"" + uuid7(0xdff) + "\",\"values\":[\"Respuesta\"]}]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_NOT_ACTIVE"));
        mvc.perform(post("/api/v1/organizations/" + organization + "/programs/" + program + "/status")
                .header("Authorization", token(consultant)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"CANCELLED\",\"version\":0}"))
                .andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings = {"COMPLETED", "CANCELLED"})
    void closedProgramsPreservePendingWorkAndRefuseAllProgramMutations(String terminal) throws Exception {
        var created = mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(body())).andExpect(status().isCreated())
                .andReturn().getResponse();
        var tree = json.readTree(created.getContentAsString());
        var id = UUID.fromString(tree.path("id").asText());
        var assignmentId = UUID.fromString(tree.path("assignees").get(0).path("assignmentId").asText());
        String survey = "{\"title\":\"Encuesta\",\"instructions\":\"Responde\",\"questions\":["
                + "{\"prompt\":\"¿Qué aprendiste?\",\"type\":\"OPEN_TEXT\",\"position\":1}]}";
        mvc.perform(post(evaluationPath(id)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(survey)).andExpect(status().isCreated());
        mvc.perform(post(collaboratorPath() + "/" + id + "/submission").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(id,collaborator,"Entrega conservada")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));

        var base = "/api/v1/organizations/" + organization + "/programs/" + program;
        mvc.perform(post(base + "/status").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"" + terminal + "\",\"version\":0}"))
                .andExpect(status().isOk());

        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].answers[0].values[0]").value("Entrega conservada"))
                .andExpect(jsonPath("$.items[0].survey.status").value("COMPLETED"))
                .andExpect(jsonPath("$.items[0].completionPercentage").value(100));
        mvc.perform(post(collaboratorPath() + "/" + id + "/submission").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(id,collaborator,"No guardar")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_NOT_ACTIVE"));
        mvc.perform(post(surveyResponsePath(id)).header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"answers\":[{\"questionId\":\"" + uuid7(0xdff) + "\",\"values\":[\"Respuesta\"]}]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_NOT_ACTIVE"));
        mvc.perform(post(reviewPath(id, assignmentId)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_NOT_ACTIVE"));
        mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(allBody()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        mvc.perform(post(evaluationPath(id)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(survey))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        mvc.perform(post(base + "/modules").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Otra dimensión\",\"position\":2}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        mvc.perform(post(base + "/modules/" + module + "/sessions").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Otra sesión\",\"scheduledDate\":\"2026-10-01\",\"position\":2}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        mvc.perform(put(base + "/disc-profiles/" + enrollment).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"dominant\":80,\"influential\":65,\"serene\":30,\"conscientious\":45}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
    }

    @Test void requiresAuthenticationAndDoesNotExposeUnknownSessions() throws Exception {
        mvc.perform(get(consultantPath())).andExpect(status().isUnauthorized());
        mvc.perform(get(collaboratorPath())).andExpect(status().isUnauthorized());
        mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON)
                .content(body().replace(session.toString(), uuid7(0xdff).toString())))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("PROGRAM_NOT_FOUND"));
    }

    @Test void editsContentWithoutChangingIdentityAndRejectsStaleVersions() throws Exception {
        var activity = createAdminActivity(true, 1);
        mvc.perform(put(adminPath("dimensions", module)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Interior actualizado","description":"Descripción","version":0}
                """)).andExpect(status().isNoContent());
        mvc.perform(put(adminPath("sessions", session)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"name":"Sesión actualizada","objective":"Objetivo revisado","scheduledDate":"2026-10-02","version":0}
                """)).andExpect(status().isNoContent());
        mvc.perform(put(adminPath("activities", activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(editBody(0, "Nuevas instrucciones")))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(activity.toString()))
                .andExpect(jsonPath("$.items[0].instructions").value("Nuevas instrucciones"))
                .andExpect(jsonPath("$.items[0].dimensionName").value("Interior actualizado"))
                .andExpect(jsonPath("$.items[0].sessionName").value("Sesión actualizada"));
        mvc.perform(put(adminPath("activities", activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(editBody(0, "No sobrescribir")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_VERSION_CONFLICT"));
    }

    @Test void reordersActivitiesAtomicallyAndKeepsUniquePositivePositions() throws Exception {
        var first = createAdminActivity(true, 1);
        var second = createAdminActivity(true, 2);
        mvc.perform(post(adminPath("activities", second) + "/move").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"direction\":\"UP\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(second.toString()))
                .andExpect(jsonPath("$.items[0].position").value(1))
                .andExpect(jsonPath("$.items[1].id").value(first.toString()))
                .andExpect(jsonPath("$.items[1].position").value(2));
        mvc.perform(post(adminPath("activities", first) + "/move").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"direction\":\"UP\"}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_VERSION_CONFLICT"));
    }

    @Test void reordersDimensionsAndSessionsOnlyAmongTheirSiblings() throws Exception {
        var base = consultantPath().replace("/activities", "");
        var dimResponse = mvc.perform(post(base + "/modules").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Otra\",\"position\":2}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var dimension = UUID.fromString(json.readTree(dimResponse.getContentAsString()).path("id").asText());
        mvc.perform(post(adminPath("dimensions", dimension) + "/move").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"direction\":\"UP\"}"))
                .andExpect(status().isNoContent());
        var sessionResponse = mvc.perform(post(base + "/modules/" + module + "/sessions").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Segunda\",\"scheduledDate\":\"2026-10-02\",\"position\":2}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var second = UUID.fromString(json.readTree(sessionResponse.getContentAsString()).path("id").asText());
        mvc.perform(post(adminPath("sessions", second) + "/move").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"direction\":\"UP\"}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(base + "/modules").header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(dimension.toString()))
                .andExpect(jsonPath("$.items[1].sessions[0].id").value(second.toString()));
        assertThat(jdbcTemplate.queryForObject("select module_id from rti.program_sessions where id=?", UUID.class, second)).isEqualTo(module);
    }

    @Test void archivesPendingAssignmentsAndRestoresThemWithoutDeletingData() throws Exception {
        var activity = createAdminActivity(true, 1);
        mvc.perform(post(adminPath("dimensions", module) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":true}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(consultantPath()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(get(consultantPath() + "?includeArchived=true").header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(activity.toString()));
        mvc.perform(post(adminPath("activities", activity) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":false}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_PARENT_ARCHIVED"));
        mvc.perform(post(adminPath("dimensions", module) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1,\"archived\":false}"))
                .andExpect(status().isNoContent());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(activity.toString()));
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=?", Long.class, activity)).isEqualTo(2);
    }

    @Test void deletionRequiresNoAssignmentsAtAnyDescendant() throws Exception {
        var activity = createAdminActivity(true, 1);
        for (var target : java.util.Map.of("dimensions", module, "sessions", session, "activities", activity).entrySet()) {
            mvc.perform(post(adminPath(target.getKey(), target.getValue()) + "/delete").header("Authorization", token(consultant))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_HAS_ASSIGNMENTS"));
        }
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.program_activities where id=?", Long.class, activity)).isEqualTo(1);
    }

    @Test void deletesUnassignedSubtreeIncludingItsSurvey() throws Exception {
        var activity = createAdminActivity(false, 1);
        createAdminSurvey(activity);
        mvc.perform(post(adminPath("dimensions", module) + "/delete").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isNoContent());
        for (String table : java.util.List.of("program_modules", "program_sessions", "program_activities", "activity_evaluations", "activity_evaluation_questions")) {
            assertThat(jdbcTemplate.queryForObject("select count(*) from rti." + table + " where organization_id=?", Long.class, organization)).isZero();
        }
    }

    @Test void protectsDeliveredInstructionsSurveyAndArchiveButAllowsMetadataCorrections() throws Exception {
        var activity = createAdminActivity(true, 1);
        createAdminSurvey(activity);
        mvc.perform(post(collaboratorPath() + "/" + activity + "/submission").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(activity,collaborator,"Entrega conservada")))
                .andExpect(status().isOk());
        mvc.perform(put(adminPath("activities", activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(editBody(0, "Cambiar instrucciones")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_HAS_SUBMISSIONS"));
        mvc.perform(put(adminPath("activities", activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(editBody(0, "Describe tu avance.")))
                .andExpect(status().isNoContent());
        mvc.perform(put(adminPath("activities", activity) + "/survey").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(adminSurveyBody().replaceFirst("\\{", "{\"version\":0,")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_HAS_SUBMISSIONS"));
        for (var target : java.util.Map.of("dimensions", module, "sessions", session).entrySet()) {
            mvc.perform(post(adminPath(target.getKey(), target.getValue()) + "/archive").header("Authorization", token(consultant))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":true}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_HAS_SUBMISSIONS"));
        }
        mvc.perform(post(adminPath("activities", activity) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1,\"archived\":true}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_HAS_SUBMISSIONS"));
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].answers[0].values[0]").value("Entrega conservada"));
    }

    @Test void editsSurveyBeforeDeliveryAndAdvancesVersionEvenWhenOnlyQuestionsChange() throws Exception {
        var activity = createAdminActivity(true, 1);
        var original = createAdminSurvey(activity);
        mvc.perform(put(adminPath("activities", activity) + "/survey").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(adminSurveyBody().replace("¿Qué aprendiste?", "¿Qué descubriste?").replaceFirst("\\{", "{\"version\":0,")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1))
                .andExpect(jsonPath("$.questions[0].prompt").value("¿Qué descubriste?"));
        var newQuestion = jdbcTemplate.queryForObject("select id from rti.activity_evaluation_questions where evaluation_id=?", UUID.class, UUID.fromString(original.path("id").asText()));
        assertThat(newQuestion.toString()).isNotEqualTo(original.path("questions").get(0).path("id").asText());
        mvc.perform(put(adminPath("activities", activity) + "/survey").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(adminSurveyBody().replaceFirst("\\{", "{\"version\":0,")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_VERSION_CONFLICT"));
    }

    @Test void reordersSurveyQuestionsBeforeDeliveryAndKeepsThatOrderForConsultantAndCollaborator() throws Exception {
        var activity=createAdminActivity(true,1);
        var original="""
                {"title":"Encuesta ordenada","instructions":null,"questions":[
                  {"prompt":"Nivel de acuerdo","type":"AGREEMENT_SCALE","position":1},
                  {"prompt":"Reflexión final","type":"OPEN_TEXT","position":2}
                ]}
                """;
        mvc.perform(post(evaluationPath(activity)).header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(original)).andExpect(status().isCreated());
        var reordered="""
                {"title":"Encuesta ordenada","instructions":null,"version":0,"questions":[
                  {"prompt":"Reflexión final","type":"OPEN_TEXT","position":1},
                  {"prompt":"Nivel de acuerdo","type":"AGREEMENT_SCALE","position":2}
                ]}
                """;
        mvc.perform(put(adminPath("activities",activity)+"/survey").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(reordered)).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1)).andExpect(jsonPath("$.questions[0].prompt").value("Reflexión final"))
                .andExpect(jsonPath("$.questions[0].position").value(1)).andExpect(jsonPath("$.questions[1].prompt").value("Nivel de acuerdo"))
                .andExpect(jsonPath("$.questions[1].position").value(2));
        mvc.perform(get(agendaBase()+"/evaluations").header("Authorization",token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].questions[0].prompt").value("Reflexión final"));
        mvc.perform(post(collaboratorPath()+"/"+activity+"/submission").header("Authorization",token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(activity,collaborator,"Actividad realizada"))).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].survey.questions[0].prompt").value("Reflexión final"))
                .andExpect(jsonPath("$.items[0].survey.questions[1].prompt").value("Nivel de acuerdo"));
        mvc.perform(put(adminPath("activities",activity)+"/survey").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(original.replaceFirst("\\{","{\"version\":1,")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_HAS_SUBMISSIONS"));
        mvc.perform(get(agendaBase()+"/evaluations").header("Authorization",token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].version").value(1))
                .andExpect(jsonPath("$.items[0].questions[0].prompt").value("Reflexión final"));
    }

    @Test void duplicateCopiesDefinitionAndSurveyButNotSubmissionsAndUsesSessionAgenda() throws Exception {
        var activity = createAdminActivity(true, 1);
        var survey = createAdminSurvey(activity);
        mvc.perform(post(collaboratorPath() + "/" + activity + "/submission").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(activity,collaborator,"No copiar"))).andExpect(status().isOk());
        var response = mvc.perform(post(adminPath("activities", activity) + "/duplicate").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var copy = UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
        assertThat(copy).isNotEqualTo(activity);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=? and status='ASSIGNED' and response_text is null and submitted_at is null", Long.class, copy)).isEqualTo(2);
        var copiedSurvey = jdbcTemplate.queryForObject("select id from rti.activity_evaluations where activity_id=?", UUID.class, copy);
        assertThat(copiedSurvey.toString()).isNotEqualTo(survey.path("id").asText());
        var copiedQuestion = jdbcTemplate.queryForObject("select id from rti.activity_evaluation_questions where evaluation_id=?", UUID.class, copiedSurvey);
        assertThat(copiedQuestion.toString()).isNotEqualTo(survey.path("questions").get(0).path("id").asText());
        mvc.perform(get(consultantPath()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[1].title").value("Reflexión general (copia)"))
                .andExpect(jsonPath("$.items[1].position").value(2));
    }

    @Test void duplicateUsesOnlyScheduledCollaboratorsAndDoesNotExposeOtherOrganizations() throws Exception {
        var activity = createAdminActivity(false, 1);
        agendaDates();
        setAgenda(agendaToday().plusDays(1),null,"",enrollment).andExpect(status().isOk());
        mvc.perform(post(adminPath("activities", activity) + "/duplicate").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isCreated());
        mvc.perform(post(adminPath("activities", activity) + "/delete").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}")).andExpect(status().isForbidden());
        mvc.perform(post(adminPath("activities", activity) + "/delete").contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0}")).andExpect(status().isUnauthorized());
        mvc.perform(put(adminPath("activities", uuid7(0xeff))).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(editBody(0, "No existe"))).andExpect(status().isNotFound());
        mvc.perform(put(adminPath("activities", activity).replace(organization.toString(), uuid7(0xefe).toString()))
                .header("Authorization", token(consultant)).contentType(MediaType.APPLICATION_JSON).content(editBody(0, "Ajeno")))
                .andExpect(status().isNotFound());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
        mvc.perform(get(collaboratorPath()).header("Authorization", token(otherCollaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
    }

    @Test void completedProgramRejectsAllContentAdministration() throws Exception {
        var activity = createAdminActivity(true, 1);
        createAdminSurvey(activity);
        mvc.perform(post(consultantPath().replace("/activities", "/status")).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COMPLETED\",\"version\":0}"))
                .andExpect(status().isOk());
        for (String action : java.util.List.of("delete", "archive", "move", "duplicate")) {
            mvc.perform(post(adminPath("activities", activity) + "/" + action).header("Authorization", token(consultant))
                    .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":true,\"direction\":\"UP\"}"))
                    .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        }
        mvc.perform(put(adminPath("activities", activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(editBody(0, "Bloqueada")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
    }

    @Test void restoringParentPreservesTheOwnArchiveFlagOfItsChildren() throws Exception {
        var archived = createAdminActivity(true, 1);
        var visible = createAdminActivity(true, 2);
        mvc.perform(post(adminPath("activities", archived) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":true}")).andExpect(status().isNoContent());
        mvc.perform(post(adminPath("dimensions", module) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":true}")).andExpect(status().isNoContent());
        mvc.perform(post(adminPath("dimensions", module) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1,\"archived\":false}")).andExpect(status().isNoContent());
        mvc.perform(get(collaboratorPath()).header("Authorization", token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(visible.toString()));
        mvc.perform(post(collaboratorPath() + "/" + archived + "/submission").header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(archived,collaborator,"No guardar en archivada")))
                .andExpect(status().isNotFound());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=? and submitted_at is not null", Long.class, archived)).isZero();
    }

    @Test void activityCannotBeDeliveredAsFreeTextOrWithoutItsForm() throws Exception {
        var activity=createAdminActivity(true,1);
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"responseText\":\"El texto libre ya no es una entrega\"}")).andExpect(status().isBadRequest());
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
            .content("{\"version\":0,\"answers\":[{\"questionId\":\""+uuid7(0xdff)+"\",\"values\":[\"Respuesta\"]}]}")).andExpect(status().isNotFound());
        createAdminSurvey(activity);
        submitNotificationActivity(activity);
        mvc.perform(put(adminPath("activities",activity)+"/survey").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
            .content(adminSurveyBody().replaceFirst("\\{","{\"version\":0,"))).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONTENT_HAS_SUBMISSIONS"));
    }

    @Test void numericScaleSupportsEditingDuplicationStrictAnswersAndNumericResultsAndExports() throws Exception {
        var activity=createAdminActivity(true,1);
        var definition="""
                {"title":"Encuesta numérica","instructions":null,"questions":[
                  {"prompt":"Nivel genérico","type":"NUMERIC_SCALE","position":1},
                  {"prompt":"Acuerdo","type":"AGREEMENT_SCALE","position":2},
                  {"prompt":"Probabilidad","type":"LIKELIHOOD_SCALE","position":3}
                ]}
                """;
        mvc.perform(post(evaluationPath(activity)).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON).content(definition))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.questions[0].type").value("NUMERIC_SCALE"));
        var edited=mvc.perform(put(adminPath("activities",activity)+"/survey").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
                .content(definition.replaceFirst("\\{","{\"version\":0,"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1)).andReturn().getResponse();
        var questions=json.readTree(edited.getContentAsString()).path("questions");
        mvc.perform(get(resultsPath()).param("activityId",activity.toString()).header("Authorization",token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.surveys[0].questions[0].average").isEmpty())
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution.length()").value(5))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[0].count").value(0));
        var copyResponse=mvc.perform(post(adminPath("activities",activity)+"/duplicate").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}")).andExpect(status().isCreated()).andReturn().getResponse();
        var copy=UUID.fromString(json.readTree(copyResponse.getContentAsString()).path("id").asText());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluation_questions q join rti.activity_evaluations e on e.id=q.evaluation_id where e.activity_id=? and q.question_type='NUMERIC_SCALE'",Long.class,copy)).isEqualTo(1);

        var invalid=java.util.List.of(java.util.List.of("0"),java.util.List.of("6"),java.util.List.of("4.5"),java.util.List.of("texto"),
                java.util.List.of(""),java.util.List.of("1","2"),java.util.List.<String>of());
        for(var values:invalid) mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(numericSurveyAnswers(questions,values))).andExpect(status().isBadRequest());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluation_responses where organization_id=?",Long.class,organization)).isZero();
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(numericSurveyAnswers(questions,java.util.List.of("1")))).andExpect(status().isOk());
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(otherCollaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(numericSurveyAnswers(questions,java.util.List.of("5")))).andExpect(status().isOk());
        mvc.perform(get(resultsPath()).param("activityId",activity.toString()).header("Authorization",token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.agreementAverage").value(5.0)).andExpect(jsonPath("$.summary.agreementAnswers").value(2))
                .andExpect(jsonPath("$.summary.likelihoodAverage").value(1.0)).andExpect(jsonPath("$.summary.likelihoodAnswers").value(2))
                .andExpect(jsonPath("$.surveys[0].questions[0].average").value(3.0))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[0].label").value("1"))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[0].count").value(1))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[0].percentage").value(50.0))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[4].label").value("5"))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[4].count").value(1));
        var csv=mvc.perform(get(resultsPath()+"/export").param("activityId",activity.toString()).header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        var numericRows=csv.lines().filter(row->row.contains("\"NUMERIC_SCALE\"")).toList();
        assertThat(numericRows).hasSize(8).anyMatch(row->row.contains("\"1\",\"1\""))
                .noneMatch(row->row.contains("Totalmente")||row.contains("improbable"));
        var excel=mvc.perform(get(reportPath()+"/export").param("format","xlsx").header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(excel))) {
            var text=new StringBuilder(); for(var sheet:workbook) for(var row:sheet) for(var cell:row) text.append(cell.toString());
            assertThat(text.toString()).contains("NUMERIC_SCALE","Nivel genérico");
        }
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"SINGLE_CHOICE_LETTERS","SINGLE_CHOICE_WORDS"})
    void customSingleChoicePersistsEditsCopiesValidatesAndReportsWithoutAverages(String type) throws Exception {
        var activity=createAdminActivity(true,1);
        int size=type.equals("SINGLE_CHOICE_WORDS")?30:6;
        var options=java.util.stream.IntStream.rangeClosed(1,size).mapToObj(i->"Opción "+i).toList();
        var definition=customChoiceDefinition(type,options);
        var response=mvc.perform(post(evaluationPath(activity)).header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(definition)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.questions[0].options.length()").value(size)).andReturn().getResponse();
        assertThat(json.readTree(response.getContentAsString()).path("questions").get(0).path("options").get(size-1).asText()).isEqualTo(options.getLast());
        var edited=mvc.perform(put(adminPath("activities",activity)+"/survey").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(definition.replaceFirst("\\{","{\"version\":0,")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1)).andReturn().getResponse();
        var questionId=json.readTree(edited.getContentAsString()).path("questions").get(0).path("id").asText();
        entityManager.clear(); // Read the persisted array, not just the freshly created entity.
        mvc.perform(get(evaluationsPath()).header("Authorization",token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].questions[0].options[0]").value(options.getFirst()));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].survey.questions[0].options.length()").value(size));
        var copyResult=mvc.perform(post(adminPath("activities",activity)+"/duplicate").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}")).andExpect(status().isCreated()).andReturn().getResponse();
        var copy=UUID.fromString(json.readTree(copyResult.getContentAsString()).path("id").asText());
        assertThat(jdbcTemplate.queryForObject("select array_to_string(q.options,'|') from rti.activity_evaluation_questions q join rti.activity_evaluations e on e.id=q.evaluation_id where e.activity_id=?",String.class,copy))
                .isEqualTo(String.join("|",options));

        for(var values:java.util.List.of(java.util.List.of("No pertenece"),java.util.List.<String>of(),
                java.util.List.of(options.getFirst(),options.getLast()),java.util.List.of(options.getFirst(),options.getFirst()),java.util.List.of("1"))) {
            mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
                    .content(customChoiceAnswer(questionId,values))).andExpect(status().isBadRequest());
        }
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(customChoiceAnswer(uuid7(0xfd1).toString(),java.util.List.of(options.getLast())))).andExpect(status().isBadRequest());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluation_responses where organization_id=?",Long.class,organization)).isZero();
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(customChoiceAnswer(questionId,java.util.List.of(options.getLast())))).andExpect(status().isOk());
        mvc.perform(put(adminPath("activities",activity)+"/survey").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(definition.replaceFirst("\\{","{\"version\":1,")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("CONTENT_HAS_SUBMISSIONS"));
        mvc.perform(get(resultsPath()).param("activityId",activity.toString()).header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.agreementAverage").isEmpty())
                .andExpect(jsonPath("$.surveys[0].questions[0].average").isEmpty())
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution.length()").value(size))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[0].count").value(0))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution["+(size-1)+"].count").value(1))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution["+(size-1)+"].percentage").value(100.0));
        var csv=mvc.perform(get(resultsPath()+"/export").param("activityId",activity.toString()).header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains(type,options.getLast());
        var excel=mvc.perform(get(reportPath()+"/export").param("format","xlsx").header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try(var workbook=new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(excel))) {
            var text=new StringBuilder();for(var sheet:workbook)for(var row:sheet)for(var cell:row)text.append(cell.toString());
            assertThat(text.toString()).contains(type,options.getLast());
        }
        tenantContext.activate(uuid7(0xfde));
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluation_questions where id=?",Long.class,UUID.fromString(questionId))).isZero();
    }

    @Test void customQuestionDefinitionsRejectInvalidOptionsBeforePersistingAnything() throws Exception {
        var activity=createAdminActivity(true,1);
        for(var options:java.util.List.of(java.util.List.<String>of(),java.util.List.of("Una"),java.util.List.of("Una"," una "),
                java.util.List.of(" ","Dos"),java.util.List.of("x".repeat(201),"Dos"),
                java.util.stream.IntStream.range(0,101).mapToObj(i->"Opción "+i).toList())) {
            mvc.perform(post(evaluationPath(activity)).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
                    .content(customChoiceDefinition("SINGLE_CHOICE_WORDS",options))).andExpect(status().isBadRequest());
        }
        mvc.perform(post(evaluationPath(activity)).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
                .content(customChoiceDefinition("OPEN_TEXT",java.util.List.of("Una","Dos")))).andExpect(status().isBadRequest());
        mvc.perform(post(evaluationPath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
                .content(customChoiceDefinition("SINGLE_CHOICE_WORDS",java.util.List.of("Una","Dos")))).andExpect(status().isForbidden());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluations where activity_id=?",Long.class,activity)).isZero();
        assertThat(jdbcTemplate.queryForObject("select rti.valid_question_options('SINGLE_CHOICE_WORDS',ARRAY['Una','una'])",Boolean.class)).isFalse();
        assertThat(jdbcTemplate.queryForObject("select rti.valid_question_options('SINGLE_CHOICE_WORDS',ARRAY['Una',NULL])",Boolean.class)).isFalse();
        assertThat(jdbcTemplate.queryForObject("select rti.valid_question_options('SINGLE_CHOICE_WORDS',ARRAY['Una','Dos'])",Boolean.class)).isTrue();
    }
    private String customChoiceDefinition(String type,java.util.List<String> options) {
        return json.writeValueAsString(java.util.Map.of("title","Encuesta con opciones","questions",java.util.List.of(
                java.util.Map.of("prompt","Elige una opción","type",type,"position",1,"options",options))));
    }
    private String customChoiceAnswer(String questionId,java.util.List<String> values) {
        return json.writeValueAsString(java.util.Map.of("version",0,"answers",java.util.List.of(java.util.Map.of("questionId",questionId,"values",values))));
    }

    private String numericSurveyAnswers(tools.jackson.databind.JsonNode questions,java.util.List<String> values) {
        return json.writeValueAsString(java.util.Map.of("version",0,"answers",java.util.List.of(
                java.util.Map.of("questionId",questions.get(0).path("id").asText(),"values",values),
                java.util.Map.of("questionId",questions.get(1).path("id").asText(),"values",java.util.List.of("5")),
                java.util.Map.of("questionId",questions.get(2).path("id").asText(),"values",java.util.List.of("1")))));
    }

    @Test void surveyResultsAggregateScalesSeparatelyAndCompareTheFullHierarchy() throws Exception {
        var first = createAdminActivity(true, 1);
        var firstSurvey = createResultsSurvey(first);
        sendResults(collaborator, first, firstSurvey, "4", "5", "=1+1", java.util.List.of("Inspirado(a)", "Motivado(a)"));
        sendResults(otherCollaborator, first, firstSurvey, "2", "3", "Aprendí a escuchar", java.util.List.of("Inspirado(a)"));
        // The reporting fixture follows the same session-closing prerequisite as a real participant.
        jdbcTemplate.update("update rti.program_sessions set objective='Reconoce tu avance' where id=?",session);
        var closingResult=mvc.perform(post(consultantPath().replace("/activities","/sessions/"+session+"/survey"))
            .header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON).content(adminSurveyBody()))
            .andExpect(status().isOk()).andReturn().getResponse();
        var closingQuestion=json.readTree(closingResult.getContentAsString()).path("questions").get(0).path("id").asText();
        var closingPath=collaboratorPath().replace("/activities","/sessions/"+session);
        mvc.perform(post(closingPath+"/closure-acknowledgement").header("Authorization",token(collaborator))).andExpect(status().isOk());
        mvc.perform(post(closingPath+"/closure-response").header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(java.util.Map.of("answers",java.util.List.of(java.util.Map.of("questionId",closingQuestion,"values",java.util.List.of("Cierre completado")))))))
            .andExpect(status().isOk());
        var otherDimension = uuid7(0xe21); var otherSession = uuid7(0xe22);
        jdbcTemplate.update("""
                insert into rti.program_modules (id,organization_id,program_id,name,position,created_at,updated_at,version)
                values (?,?,?,'Exterior',2,now(),now(),0)
                """, otherDimension, organization, program);
        jdbcTemplate.update("""
                insert into rti.program_sessions (id,organization_id,program_id,module_id,name,scheduled_date,position,created_at,updated_at,version)
                values (?,?,?,?,'Segunda sesión','2026-10-02',1,now(),now(),0)
                """, otherSession, organization, program, otherDimension);
        jdbcTemplate.update("""
                INSERT INTO rti.session_schedules(organization_id,program_id,session_id,enrollment_id,scheduled_date)
                VALUES(?,?,?,?,'2026-10-05'),(?,?,?,?,'2026-10-05')
                """,organization,program,otherSession,enrollment,organization,program,otherSession,otherEnrollment);
        var response = mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(allBody().replace(session.toString(), otherSession.toString())))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var second = UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
        var secondSurvey = createResultsSurvey(second);
        sendResults(collaborator, second, secondSurvey, "1", "1", "Otro aprendizaje", java.util.List.of("Reflexivo(a)"));

        mvc.perform(get(resultsPath()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.summary.surveyCount").value(2)).andExpect(jsonPath("$.summary.assignedCount").value(4))
                .andExpect(jsonPath("$.summary.responseCount").value(3)).andExpect(jsonPath("$.summary.pendingCount").value(1))
                .andExpect(jsonPath("$.summary.participantCount").value(2)).andExpect(jsonPath("$.summary.respondentCount").value(2))
                .andExpect(jsonPath("$.summary.responseRate").value(75.0))
                .andExpect(jsonPath("$.summary.agreementAverage").value(2.33)).andExpect(jsonPath("$.summary.agreementAnswers").value(3))
                .andExpect(jsonPath("$.summary.likelihoodAverage").value(3.0))
                .andExpect(jsonPath("$.dimensions.length()").value(2)).andExpect(jsonPath("$.sessions.length()").value(2))
                .andExpect(jsonPath("$.activities.length()").value(2))
                .andExpect(jsonPath("$.dimensions[0].summary.agreementAverage").value(3.0))
                .andExpect(jsonPath("$.dimensions[1].summary.agreementAverage").value(1.0))
                .andExpect(jsonPath("$.surveys[0].questions[0].average").value(3.0))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[0].count").value(0))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[1].count").value(1))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[3].percentage").value(50.0))
                .andExpect(jsonPath("$.surveys[0].questions[3].distribution[0].value").value("Inspirado(a)"))
                .andExpect(jsonPath("$.surveys[0].questions[3].distribution[0].count").value(2))
                .andExpect(jsonPath("$.surveys[0].questions[3].distribution[0].percentage").value(100.0))
                .andExpect(jsonPath("$.surveys[0].questions[3].distribution[1].percentage").value(50.0))
                .andExpect(jsonPath("$.surveys[0].responses.length()").value(2))
                .andExpect(jsonPath("$.surveys[0].responses[0].email").isNotEmpty())
                .andExpect(jsonPath("$.surveys[0].responses[0].responseText").doesNotExist());
        mvc.perform(get(resultsPath()).param("dimensionId", otherDimension.toString()).param("sessionId", otherSession.toString())
                .param("activityId", second.toString()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.responseCount").value(1))
                .andExpect(jsonPath("$.summary.assignedCount").value(2)).andExpect(jsonPath("$.summary.agreementAverage").value(1.0))
                .andExpect(jsonPath("$.options.length()").value(2)).andExpect(jsonPath("$.surveys.length()").value(1));
        mvc.perform(get(resultsPath()).param("dimensionId", module.toString()).param("activityId", second.toString())
                .header("Authorization", token(consultant))).andExpect(status().isNotFound());
    }

    @Test void surveyResultsUseNullNotZeroForMissingAveragesAndIgnoreArchivedPendingWork() throws Exception {
        var first = createAdminActivity(true, 1); createResultsSurvey(first);
        mvc.perform(get(resultsPath()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.assignedCount").value(2))
                .andExpect(jsonPath("$.summary.responseCount").value(0)).andExpect(jsonPath("$.summary.pendingCount").value(2))
                .andExpect(jsonPath("$.summary.responseRate").value(0.0))
                .andExpect(jsonPath("$.summary.agreementAverage").isEmpty())
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution.length()").value(5))
                .andExpect(jsonPath("$.surveys[0].questions[0].distribution[0].percentage").value(0.0));
        mvc.perform(post(adminPath("activities", first) + "/archive").header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":true}")).andExpect(status().isNoContent());
        mvc.perform(get(resultsPath()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.surveyCount").value(0))
                .andExpect(jsonPath("$.summary.responseRate").isEmpty()).andExpect(jsonPath("$.surveys").isEmpty());
    }

    @Test void surveyResultsAndExportRequireConsultantAndRejectForeignScopes() throws Exception {
        var activity = createAdminActivity(true, 1); createResultsSurvey(activity);
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'LEADER'), (?, 'COMPANY_ADMIN')", collaboratorMembership, collaboratorMembership);
        for (String suffix : java.util.List.of("", "/export")) {
            mvc.perform(get(resultsPath() + suffix)).andExpect(status().isUnauthorized());
            mvc.perform(get(resultsPath() + suffix).header("Authorization", token(collaborator))).andExpect(status().isForbidden());
            mvc.perform(get(resultsPath() + suffix).param("activityId", uuid7(0xefe).toString()).header("Authorization", token(consultant)))
                    .andExpect(status().isNotFound());
            mvc.perform(get(resultsPath() + suffix).param("activityId", "not-a-uuid").header("Authorization", token(consultant)))
                    .andExpect(status().isBadRequest());
        }
        var otherOrg = uuid7(0xe31); var membership = uuid7(0xe32);
        insertOrganization(otherOrg); insertMembership(membership, otherOrg, consultant);
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'CONSULTANT')", membership);
        mvc.perform(get(resultsPath().replace(organization.toString(), otherOrg.toString())).header("Authorization", token(consultant)))
                .andExpect(status().isNotFound());
    }

    @Test void exportsFilteredSurveyAnswersAndAggregatesWithSpreadsheetProtectionAfterProgramClosure() throws Exception {
        var activity = createAdminActivity(true, 1); var survey = createResultsSurvey(activity);
        sendResults(collaborator, activity, survey, "5", "4", "=1+1", java.util.List.of("Inspirado(a)", "Motivado(a)"));
        mvc.perform(post(consultantPath().replace("/activities", "/status")).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COMPLETED\",\"version\":0}")).andExpect(status().isOk());
        var csv = mvc.perform(get(resultsPath() + "/export").param("activityId", activity.toString()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("attachment")))
                .andExpect(content().contentTypeCompatibleWith("text/csv")).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFF").contains("Comparación dimensión", "Distribución pregunta", "Promedio pregunta", "Inspirado(a)", "'=1+1");
        assertThat(csv).doesNotContain("Entrega privada para revisión");
        mvc.perform(get(resultsPath()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.responseCount").value(1));
        assertThat(jdbcTemplate.queryForObject("select answer_value from rti.activity_evaluation_answers where question_id=?", String.class,
                UUID.fromString(survey.path("questions").get(2).path("id").asText()))).isEqualTo("=1+1");
    }

    @Test void suspensionWithdrawAndReinstatementControlExistingTokensWithoutDeletingWork() throws Exception {
        var activity=createAdminActivity(true,1); var survey=createResultsSurvey(activity);
        sendResults(collaborator,activity,survey,"4","5","Respuesta conservada",java.util.List.of("Inspirado(a)"));
        changeParticipant(enrollment,0,"SUSPEND").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED"));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/me/programs/"+program).header("Authorization",token(collaborator))).andExpect(status().isNotFound());
        mvc.perform(post(collaboratorPath()+"/"+activity+"/submission").header("Authorization",token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(activity,collaborator,"No guardar"))).andExpect(status().isNotFound());
        changeParticipant(enrollment,1,"REINSTATE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].answers[0].values[0]").value("4"))
                .andExpect(jsonPath("$.items[0].completionPercentage").value(100));
        changeParticipant(enrollment,2,"WITHDRAW").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WITHDRAWN"));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isNotFound());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(otherCollaborator))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluation_responses where enrollment_id=?",Long.class,enrollment)).isEqualTo(1);
        mvc.perform(get(participantPath(enrollment)+"/history").header("Authorization",token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3)).andExpect(jsonPath("$.items[0].action").value("WITHDRAW"))
                .andExpect(jsonPath("$.items[0].previousStatus").value("ACTIVE")).andExpect(jsonPath("$.items[0].actorLabel").isNotEmpty());
    }

    @Test void completingWithPendingFormIsReadOnlyAndReinstatementPreservesProgress() throws Exception {
        var activity=createAdminActivity(true,1);var survey=createResultsSurvey(activity);
        changeParticipant(enrollment,0,"COMPLETE").andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].completionPercentage").value(0));
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
            .content(surveyResponseBody(survey))).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PARTICIPATION_READ_ONLY"));
        changeParticipant(enrollment,1,"REINSTATE").andExpect(status().isOk());
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON)
            .content(surveyResponseBody(survey))).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].sessionProgressPercentage").value(80.0));
    }

    @Test void aSuspendedCompletedEnrollmentRestoresReadOnlyRatherThanActiveAccess() throws Exception {
        changeParticipant(enrollment,0,"COMPLETE").andExpect(status().isOk());
        changeParticipant(enrollment,1,"SUSPEND").andExpect(status().isOk()).andExpect(jsonPath("$.suspendedFromStatus").value("COMPLETED"));
        changeParticipant(enrollment,2,"REINSTATE").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test void withdrawingLeaderAlsoRemovesBasicProgramMetadataButNotOtherPrograms() throws Exception {
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'LEADER')",collaboratorMembership);
        var otherProgram=uuid7(0xea1); var otherParticipant=uuid7(0xea2);
        insertProgram(otherProgram,organization);
        tenantContext.activate(organization);
        jdbcTemplate.update("""
                insert into rti.enrollments (id,organization_id,program_id,participant_membership_id,status,created_at,updated_at,version)
                values (?,?,?,?,'ACTIVE',now(),now(),0)
                """,otherParticipant,organization,otherProgram,collaboratorMembership);
        changeParticipant(enrollment,0,"WITHDRAW").andExpect(status().isOk());
        var base=consultantPath().replace("/activities","");
        mvc.perform(get(base).header("Authorization",token(collaborator))).andExpect(status().isNotFound());
        mvc.perform(get(base.replace("/"+program,"")).param("size","1").header("Authorization",token(collaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].id").value(otherProgram.toString()));
        mvc.perform(get("/api/v1/me/programs/"+otherProgram).header("Authorization",token(collaborator))).andExpect(status().isOk());
        mvc.perform(get(base+"/disc-profiles").header("Authorization",token(collaborator))).andExpect(status().isForbidden());
    }

    @Test void organizationRoleChangesAreVersionedAndVisibleInTheOtherEnrollmentHistory() throws Exception {
        var otherProgram=uuid7(0xeb1);var otherParticipant=uuid7(0xeb2);
        insertProgram(otherProgram,organization);tenantContext.activate(organization);
        jdbcTemplate.update("""
                insert into rti.enrollments (id,organization_id,program_id,participant_membership_id,status,created_at,updated_at,version)
                values (?,?,?,?,'ACTIVE',now(),now(),0)
                """,otherParticipant,organization,otherProgram,collaboratorMembership);
        mvc.perform(post(participantPath(enrollment)+"/administration").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(participantBody(0,"CHANGE_ROLE") .replace("\"confirmed\":true","\"confirmed\":true,\"role\":\"LEADER\",\"roleVersion\":0")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.access.roles[0]").value("LEADER")).andExpect(jsonPath("$.access.version").value(1));
        mvc.perform(get("/api/v1/me/programs").header("Authorization",token(collaborator))).andExpect(status().isForbidden());
        mvc.perform(get(participantPath(otherParticipant).replace(program.toString(),otherProgram.toString())+"/history").header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1)).andExpect(jsonPath("$.items[0].action").value("CHANGE_ROLE"))
                .andExpect(jsonPath("$.items[0].programId").value(program.toString()));
        mvc.perform(post(participantPath(enrollment)+"/administration").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(participantBody(1,"CHANGE_ROLE").replace("\"confirmed\":true","\"confirmed\":true,\"role\":\"COLLABORATOR\",\"roleVersion\":0")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("MEMBERSHIP_VERSION_CONFLICT"));
        mvc.perform(post(participantPath(enrollment)+"/administration").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(participantBody(1,"CHANGE_ROLE").replace("\"confirmed\":true","\"confirmed\":true,\"role\":\"COLLABORATOR\",\"roleVersion\":1")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.access.roles[0]").value("COLLABORATOR"));
        assertThat(jdbcTemplate.queryForObject("select profile_status from rti.organization_memberships where id=?",String.class,collaboratorMembership)).isEqualTo("COMPLETE");
    }

    @Test void participantAdministrationRequiresConfirmationScopeAndConsultantAndProtectsAdministrativeUsers() throws Exception {
        mvc.perform(post(participantPath(enrollment)+"/administration").contentType(MediaType.APPLICATION_JSON).content(participantBody(0,"SUSPEND"))).andExpect(status().isUnauthorized());
        mvc.perform(post(participantPath(enrollment)+"/administration").header("Authorization",token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(participantBody(0,"SUSPEND"))).andExpect(status().isForbidden());
        mvc.perform(get(participantPath(enrollment)+"/history").header("Authorization",token(collaborator))).andExpect(status().isForbidden());
        mvc.perform(post(participantPath(enrollment)+"/administration").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(participantBody(0,"SUSPEND").replace("\"confirmed\":true","\"confirmed\":false")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ENROLLMENT_CONFIRMATION_REQUIRED"));
        mvc.perform(post(participantPath(enrollment)+"/administration").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(participantBody(0,"CHANGE_ROLE").replace("\"confirmed\":true","\"confirmed\":true,\"role\":\"CONSULTANT\",\"roleVersion\":0")))
                .andExpect(status().isBadRequest());
        mvc.perform(post(participantPath(uuid7(0xeff))+"/administration").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(participantBody(0,"SUSPEND"))).andExpect(status().isNotFound());
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'CONSULTANT')",collaboratorMembership);
        changeParticipant(enrollment,0,"WITHDRAW").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PARTICIPANT_ADMINISTRATIVE_ACCESS"));
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.enrollment_changes where enrollment_id=?",Long.class,enrollment)).isZero();
    }

    @Test void staleOrInvalidTransitionsDoNotCreateAdditionalHistory() throws Exception {
        changeParticipant(enrollment,0,"SUSPEND").andExpect(status().isOk());
        changeParticipant(enrollment,0,"WITHDRAW").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ENROLLMENT_VERSION_CONFLICT"));
        changeParticipant(enrollment,1,"COMPLETE").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("ENROLLMENT_TRANSITION_NOT_ALLOWED"));
        changeParticipant(enrollment,1,"REVOKE").andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.enrollment_changes where enrollment_id=?",Long.class,enrollment)).isEqualTo(1);
    }

    @Test void restrictingAccessRemainsPossibleAfterProgramClosureButReinstatementDoesNotReopenIt() throws Exception {
        mvc.perform(post(consultantPath().replace("/activities","/status")).header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COMPLETED\",\"version\":0}")).andExpect(status().isOk());
        changeParticipant(enrollment,0,"SUSPEND").andExpect(status().isOk());
        changeParticipant(enrollment,1,"REINSTATE").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        changeParticipant(enrollment,1,"WITHDRAW").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WITHDRAWN"));
        mvc.perform(get(participantPath(enrollment)+"/history").header("Authorization",token(consultant))).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(strings={"UPDATE","DELETE"})
    void enrollmentHistoryIsTenantIsolatedAndImmutableForTheRuntimeRole(String operation) throws Exception {
        changeParticipant(enrollment,0,"SUSPEND").andExpect(status().isOk());
        tenantContext.activate(uuid7(0xeec));
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.enrollment_changes where enrollment_id=?",Long.class,enrollment)).isZero();
        tenantContext.activate(organization);
        org.assertj.core.api.Assertions.assertThatThrownBy(()->jdbcTemplate.update(operation.equals("UPDATE")
                ?"update rti.enrollment_changes set reason='No permitido' where enrollment_id=?"
                :"delete from rti.enrollment_changes where enrollment_id=?",enrollment)).isInstanceOf(org.springframework.dao.DataAccessException.class);
    }

    private String participantPath(UUID id) {return consultantPath().replace("/activities","/enrollments/"+id);}
    private String participantBody(long version,String action) {return "{\"version\":"+version+",\"action\":\""+action+"\",\"reason\":\"Cambio de prueba\",\"confirmed\":true}";}
    private org.springframework.test.web.servlet.ResultActions changeParticipant(UUID id,long version,String action) throws Exception {
        return mvc.perform(post(participantPath(id)+"/administration").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON).content(participantBody(version,action)));
    }

    @Test void programReportsIncludeUnassignedPeopleAndIndividualSurveyScopeNeverLeaksOthers() throws Exception {
        var activity = createAdminActivity(true, 1); var survey = createResultsSurvey(activity);
        sendResults(collaborator, activity, survey, "4", "5", "Respuesta propia", java.util.List.of("Inspirado(a)"));
        sendResults(otherCollaborator, activity, survey, "2", "1", "Respuesta ajena", java.util.List.of("Retado(a)"));
        mvc.perform(get(reportPath()).header("Authorization", token(consultant))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.summary.assigned").value(2))
                .andExpect(jsonPath("$.summary.progressPercentage").value(80.0)).andExpect(jsonPath("$.summary.approvalPercentage").value(0.0))
                .andExpect(jsonPath("$.surveys.summary.agreementAverage").value(3.0));
        var individual = mvc.perform(get(reportPath()).param("enrollmentId", enrollment.toString()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.participants.length()").value(1))
                .andExpect(jsonPath("$.work.length()").value(1)).andExpect(jsonPath("$.summary.assigned").value(1))
                .andExpect(jsonPath("$.surveys.summary.agreementAverage").value(4.0))
                .andExpect(jsonPath("$.surveys.surveys[0].responses.length()").value(1)).andReturn().getResponse().getContentAsString();
        assertThat(individual).contains("Respuesta propia").doesNotContain("Respuesta ajena", "Entrega privada para revisión", "responseText", "reviewComment", "disc");
        assertThat(individual).doesNotContain(otherCollaborator + "@example.test");
        var bytes = mvc.perform(get(reportPath() + "/export").param("format", "xlsx").param("enrollmentId", enrollment.toString())
                .header("Authorization", token(consultant))).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andReturn().getResponse().getContentAsByteArray();
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            assertThat(book.getNumberOfSheets()).isEqualTo(4);
            var texts = new StringBuilder();
            for (var sheet : book) for (var row : sheet) for (var cell : row) texts.append(cell.toString());
            assertThat(texts.toString()).contains("Respuesta propia").doesNotContain("Respuesta ajena", "Entrega privada para revisión");
        }
        var csv = mvc.perform(get(reportPath() + "/export").param("format", "csv").param("enrollmentId", enrollment.toString())
                .header("Authorization", token(consultant))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8);
        assertThat(csv).contains("Respuesta propia").doesNotContain("Respuesta ajena");
    }

    @Test void reportsShowNoAssignmentsHonestlyAndKeepWithdrawnParticipantsAfterClosure() throws Exception {
        mvc.perform(get(reportPath()).header("Authorization", token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.participants.length()").value(2)).andExpect(jsonPath("$.summary.assigned").value(0))
                .andExpect(jsonPath("$.summary.progressPercentage").isEmpty()).andExpect(jsonPath("$.summary.onTimePercentage").isEmpty());
        createAdminActivity(true, 1);
        changeParticipant(enrollment, 0, "WITHDRAW").andExpect(status().isOk());
        mvc.perform(post(consultantPath().replace("/activities", "/status")).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"status\":\"COMPLETED\",\"version\":0}")).andExpect(status().isOk());
        mvc.perform(get(reportPath()).header("Authorization", token(consultant))).andExpect(status().isOk())
                .andExpect(jsonPath("$.enrollmentCounts.WITHDRAWN").value(1)).andExpect(jsonPath("$.summary.assigned").value(2))
                .andExpect(jsonPath("$.programStatus").value("COMPLETED"));
    }

    @Test void reportProgressUsesEightyPercentForPendingSessionClosureAndTimezoneAtDeadline() throws Exception {
        var activity = createAdminActivity(true, 1); var survey = createResultsSurvey(activity);
        mvc.perform(get(reportPath()).param("enrollmentId", enrollment.toString()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.summary.progressPercentage").value(0.0))
                .andExpect(jsonPath("$.summary.surveysCompleted").value(0));
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization", token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(surveyResponseBody(survey))).andExpect(status().isOk());
        jdbcTemplate.update("update rti.activity_assignments set submitted_at='2026-10-09T04:59:00Z' where activity_id=? and enrollment_id=?", activity, enrollment);
        jdbcTemplate.update("update rti.activity_evaluation_responses set completed_at='2026-10-09T04:59:00Z' where activity_id=? and enrollment_id=?", activity, enrollment);
        entityManager.clear();
        mvc.perform(get(reportPath()).param("enrollmentId", enrollment.toString()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.timeZone").value("America/Bogota"))
                .andExpect(jsonPath("$.work[0].onTime").value(true)).andExpect(jsonPath("$.summary.progressPercentage").value(80.0));
        jdbcTemplate.update("update rti.activity_assignments set submitted_at='2026-10-09T05:00:00Z' where activity_id=? and enrollment_id=?", activity, enrollment);
        entityManager.clear();
        mvc.perform(get(reportPath()).param("enrollmentId", enrollment.toString()).header("Authorization", token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.work[0].onTime").value(false));
    }

    @Test void reportsAndBothExportsRequireConsultantAndScopedIdentifiers() throws Exception {
        for (String suffix : java.util.List.of("", "/export?format=csv", "/export?format=xlsx")) {
            mvc.perform(get(reportPath() + suffix)).andExpect(status().isUnauthorized());
            mvc.perform(get(reportPath() + suffix).header("Authorization", token(collaborator))).andExpect(status().isForbidden());
            mvc.perform(get(reportPath().replace(organization.toString(), uuid7(0xfef).toString()) + suffix)
                    .header("Authorization", token(consultant))).andExpect(status().isNotFound());
            mvc.perform(get(reportPath() + suffix).param("enrollmentId", uuid7(0xfee).toString()).header("Authorization", token(consultant)))
                    .andExpect(status().isNotFound());
        }
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'LEADER'), (?, 'COMPANY_ADMIN')", collaboratorMembership, collaboratorMembership);
        mvc.perform(get(reportPath()).header("Authorization", token(collaborator))).andExpect(status().isForbidden());
        mvc.perform(get(reportPath()).param("enrollmentId", "invalid").header("Authorization", token(consultant))).andExpect(status().isBadRequest());
        mvc.perform(get(reportPath() + "/export").param("format", "pdf").header("Authorization", token(consultant))).andExpect(status().isBadRequest());
    }

    private String reportPath() { return consultantPath().replace("/activities", "/reports"); }
    private String resultsPath() { return consultantPath().replace("/activities", "/survey-results"); }
    private tools.jackson.databind.JsonNode createResultsSurvey(UUID activity) throws Exception {
        var response = mvc.perform(post(evaluationPath(activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("""
                {"title":"Encuesta de experiencia","instructions":"Responde","questions":[
                  {"prompt":"¿Estás de acuerdo?","type":"AGREEMENT_SCALE","position":1},
                  {"prompt":"¿Lo aplicarás?","type":"LIKELIHOOD_SCALE","position":2},
                  {"prompt":"¿Qué aprendiste?","type":"OPEN_TEXT","position":3},
                  {"prompt":"¿Cómo te sientes?","type":"EMOTION_MULTI_SELECT","position":4}]}
                """)).andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsString());
    }
    private void sendResults(UUID actor, UUID activity, tools.jackson.databind.JsonNode survey, String agreement, String likelihood, String open, java.util.List<String> emotions) throws Exception {
        var values = java.util.List.of(java.util.List.of(agreement), java.util.List.of(likelihood), java.util.List.of(open), emotions);
        var answers = java.util.stream.IntStream.range(0, 4).mapToObj(i -> java.util.Map.of("questionId", survey.path("questions").get(i).path("id").asText(), "values", values.get(i))).toList();
        mvc.perform(post(surveyResponsePath(activity)).header("Authorization", token(actor))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(java.util.Map.of("answers", answers, "version", 0)))).andExpect(status().isOk());
    }

    @Test void notificationsArePrivatePersistentAndReadIdempotently() throws Exception {
        createAdminActivity(true, 1);
        var own = inbox(collaborator);
        assertThat(own.path("unreadCount").asLong()).isEqualTo(1);
        var id = own.path("items").get(0).path("id").asText();
        assertThat(own.path("items").get(0).path("kind").asText()).isEqualTo("ACTIVITY_ASSIGNED");
        assertThat(inbox(consultant).path("items").size()).isZero();
        mvc.perform(post("/api/v1/me/notifications/"+id+"/read").header("Authorization",token(otherCollaborator)))
                .andExpect(status().isNotFound());
        for(int i=0;i<2;i++) mvc.perform(post("/api/v1/me/notifications/"+id+"/read").header("Authorization",token(collaborator)))
                .andExpect(status().isNoContent()).andExpect(header().string("Cache-Control","no-store"));
        assertThat(inbox(collaborator).path("unreadCount").asLong()).isZero();
        assertThat(inbox(collaborator).path("items").get(0).path("readAt").isNull()).isFalse();
        assertThat(inbox(otherCollaborator).path("unreadCount").asLong()).isEqualTo(1);
        mvc.perform(get("/api/v1/me/notifications")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/me/notifications/"+id+"/read")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/me/notifications?beforeId="+id).header("Authorization",token(collaborator)))
                .andExpect(status().isBadRequest());
    }

    @Test void notificationDeliveryFollowsAssignmentsSubmissionsAndReviewsWithoutDuplicates() throws Exception {
        var activity=createAdminActivity(true,1);
        var assignment=jdbcTemplate.queryForObject("select id from rti.activity_assignments where activity_id=? and enrollment_id=?",UUID.class,activity,enrollment);
        notifications.record(organization,assignment,com.reflejatuinterior.participation.application.Notifications.Kind.ACTIVITY_ASSIGNED);
        assertThat(inbox(collaborator).path("items").size()).isEqualTo(1);
        submitNotificationActivity(activity);
        var received=inbox(consultant);
        assertThat(received.path("unreadCount").asLong()).isEqualTo(1);
        assertThat(received.path("items").get(0).path("kind").asText()).isEqualTo("SUBMISSION_RECEIVED");
          assertThat(received.path("items").get(0).path("participantName").asText()).isEqualTo(collaborator+"@example.test");
        assertThat(received.toString()).doesNotContain("responseText","reviewComment");
        mvc.perform(post(reviewPath(activity,assignment)).header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"REQUEST_CHANGES\",\"comment\":\"Ajusta la respuesta\"}"))
                .andExpect(status().isOk());
        assertThat(inbox(consultant).path("items").size()).isZero();
        assertThat(inbox(collaborator).toString()).contains("CHANGES_REQUESTED");
        submitNotificationActivity(activity);
        assertThat(inbox(consultant).path("items").size()).isEqualTo(1);
        assertThat(inbox(consultant).path("items").get(0).path("id").asText())
                .isNotEqualTo(received.path("items").get(0).path("id").asText());
        mvc.perform(post(reviewPath(activity,assignment)).header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"decision\":\"APPROVE\"}"))
                .andExpect(status().isOk());
        assertThat(inbox(collaborator).toString()).contains("ACTIVITY_APPROVED");
        assertThat(inbox(otherCollaborator).toString()).doesNotContain("ACTIVITY_APPROVED","CHANGES_REQUESTED");
    }

    @Test void formSubmissionDoesNotCreateAnObsoletePostActivitySurveyReminder() throws Exception {
        var activity=createAdminActivity(true,1);createAdminSurvey(activity);submitNotificationActivity(activity);
        assertThat(inbox(collaborator).toString()).doesNotContain("SURVEY_PENDING");
        assertThat(inbox(consultant).toString()).contains("SUBMISSION_RECEIVED");
    }

    @Test void notificationsRespectDraftClosedArchivedAndSuspendedStates() throws Exception {
        jdbcTemplate.update("update rti.programs set status='DRAFT' where id=?",program);
        var activity=createAdminActivity(true,1);
        assertThat(inbox(collaborator).path("items").size()).isZero();
        jdbcTemplate.update("update rti.programs set status='ACTIVE' where id=?",program);
        var notification=inbox(collaborator).path("items").get(0).path("id").asText();
        jdbcTemplate.update("update rti.enrollments set status='SUSPENDED',suspended_from_status='ACTIVE' where id=?",enrollment);
        assertThat(inbox(collaborator).path("unreadCount").asLong()).isZero();
        mvc.perform(post("/api/v1/me/notifications/"+notification+"/read").header("Authorization",token(collaborator)))
                .andExpect(status().isNotFound());
        jdbcTemplate.update("update rti.enrollments set status='ACTIVE',suspended_from_status=NULL where id=?",enrollment);
        assertThat(inbox(collaborator).path("unreadCount").asLong()).isEqualTo(1);
        jdbcTemplate.update("update rti.program_activities set archived=true where id=?",activity);
        assertThat(inbox(collaborator).path("items").size()).isZero();
        jdbcTemplate.update("update rti.program_activities set archived=false where id=?",activity);
        jdbcTemplate.update("update rti.programs set status='COMPLETED' where id=?",program);
        assertThat(inbox(collaborator).path("items").size()).isZero();
    }

    @Test void notificationAccessIsRecheckedAfterMembershipRoleAndProfileChanges() throws Exception {
        var activity=createAdminActivity(true,1);
        submitNotificationActivity(activity);
        assertThat(inbox(consultant).path("items").size()).isEqualTo(1);
        jdbcTemplate.update("update rti.membership_roles set role='COMPANY_ADMIN' where membership_id=?",consultantMembership);
        assertThat(inbox(consultant).path("items").size()).isZero();
        jdbcTemplate.update("update rti.organization_memberships set profile_status='PENDING' where id=?",collaboratorMembership);
        assertThat(inbox(collaborator).path("items").size()).isZero();
        jdbcTemplate.update("update rti.organization_memberships set profile_status='COMPLETE',status='REVOKED' where id=?",collaboratorMembership);
        assertThat(inbox(collaborator).path("items").size()).isZero();
        jdbcTemplate.update("update rti.users set status='DEACTIVATED' where id=?",collaborator);
        mvc.perform(get("/api/v1/me/notifications").header("Authorization",token(collaborator))).andExpect(status().isForbidden());
    }

    @Test void notificationTableAndInboxAreTenantIsolated() throws Exception {
        createAdminActivity(true,1);
        var otherOrg=uuid7(0xdfe);
        insertOrganization(otherOrg);
        tenantContext.activate(otherOrg);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_notifications",Long.class)).isZero();
        tenantContext.activate(organization);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_notifications",Long.class)).isEqualTo(2);
        var alien=uuid7(0xdfa); var alienMembership=uuid7(0xdfb);
        insertUser(alien); insertMembership(alienMembership,otherOrg,alien);
        jdbcTemplate.update("insert into rti.membership_roles values (?,'CONSULTANT')",alienMembership);
        assertThat(inbox(alien).path("items").size()).isZero();
    }

    @Test void notificationKeysetPaginationPreservesEqualTimestampItemsAndExactUnreadCount() throws Exception {
        createAdminActivity(true,1);
        var first=inbox(collaborator).path("items").get(0);
        var assignment=UUID.fromString(first.path("assignmentId").asText());
        for(int i=1;i<25;i++) jdbcTemplate.update("""
                insert into rti.activity_notifications(organization_id,program_id,assignment_id,recipient_membership_id,kind,source_version)
                values(?,?,?,?,'ACTIVITY_ASSIGNED',?)
                """,organization,program,assignment,collaboratorMembership,i);
        var page=inbox(collaborator);
        assertThat(page.path("items").size()).isEqualTo(20);
        assertThat(page.path("unreadCount").asLong()).isEqualTo(25);
        assertThat(page.path("hasMore").asBoolean()).isTrue();
        var last=page.path("items").get(19);
        var second=mvc.perform(get("/api/v1/me/notifications").param("before",last.path("createdAt").asText())
                .param("beforeId",last.path("id").asText()).header("Authorization",token(collaborator)))
                .andExpect(status().isOk()).andReturn().getResponse();
        var tail=json.readTree(second.getContentAsString());
        assertThat(tail.path("items").size()).isEqualTo(5);
        assertThat(tail.path("hasMore").asBoolean()).isFalse();
        var ids=new java.util.HashSet<String>();
        page.path("items").forEach(n -> ids.add(n.path("id").asText()));
        tail.path("items").forEach(n -> assertThat(ids.add(n.path("id").asText())).isTrue());
    }

    private tools.jackson.databind.JsonNode inbox(UUID user) throws Exception {
        var result=mvc.perform(get("/api/v1/me/notifications").header("Authorization",token(user)))
                .andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
                .andReturn().getResponse();
        return json.readTree(result.getContentAsString());
    }
    private void submitNotificationActivity(UUID activity) throws Exception {
        mvc.perform(post(collaboratorPath()+"/"+activity+"/submission").header("Authorization",token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(activity,collaborator,"Respuesta privada")))
                .andExpect(status().isOk());
    }

    private UUID createAdminActivity(boolean assigned, int position) throws Exception {
        if (!assigned) assertThat(jdbcTemplate.queryForObject("select count(*) from rti.session_schedules where program_id=?",Long.class,program)).isZero();
        var response = mvc.perform(post(consultantPath()).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(allBody().replace("\"position\":1", "\"position\":" + position)))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return UUID.fromString(json.readTree(response.getContentAsString()).path("id").asText());
    }
    private tools.jackson.databind.JsonNode createAdminSurvey(UUID activity) throws Exception {
        var response = mvc.perform(post(evaluationPath(activity)).header("Authorization", token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content(adminSurveyBody()))
                .andExpect(status().isCreated()).andReturn().getResponse();
        return json.readTree(response.getContentAsString());
    }
    private String adminSurveyBody() { return """
            {"title":"Encuesta","instructions":"Responde","questions":[{"prompt":"¿Qué aprendiste?","type":"OPEN_TEXT","position":1}]}
            """; }
    private String editBody(long version, String instructions) {
        return "{\"title\":\"Actividad corregida\",\"instructions\":\"" + instructions + "\",\"youtubeUrl\":\"https://youtu.be/dQw4w9WgXcQ\",\"dueDate\":\"2026-11-01\",\"version\":" + version + "}";
    }
    private String adminPath(String kind, UUID id) {
        return consultantPath().replace("/activities", "/content/") + kind + "/" + id;
    }

    private String consultantPath() {
        return "/api/v1/organizations/" + organization + "/programs/" + program + "/activities";
    }
    private String collaboratorPath() { return "/api/v1/me/programs/" + program + "/activities"; }
    private String evaluationsPath() {
        return "/api/v1/organizations/" + organization + "/programs/" + program + "/evaluations";
    }
    private String evaluationPath(UUID activityId) {
        return consultantPath() + "/" + activityId + "/evaluation";
    }
    private String surveyResponsePath(UUID activityId) {
        return collaboratorPath() + "/" + activityId + "/submission";
    }
    private String reviewPath(UUID activityId, UUID assignmentId) {
        return consultantPath() + "/" + activityId + "/assignments/" + assignmentId + "/review";
    }
    @Test void sessionAgendaAssignsExistingActivitiesToTheSubgroupAndDoesNotDuplicateWorkOrNotices() throws Exception {
        agendaDates(); var first=createAdminActivity(true,1); var second=createAdminActivity(true,2);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where program_id=?",Long.class,program)).isZero();
        var date=agendaToday().plusDays(2);
        setAgenda(date,null,"",enrollment).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[0].dueDate").value(date.plusDays(3).toString()));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(otherCollaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post(collaboratorPath()+"/"+first+"/submission").header("Authorization",token(collaborator))
                .contentType(MediaType.APPLICATION_JSON).content(deliverableBody(first,collaborator,"No sobrescribir"))).andExpect(status().isOk());
        var before=jdbcTemplate.queryForList("select id,status,response_text,version,due_date from rti.activity_assignments where program_id=? order by id",program);
        long notices=jdbcTemplate.queryForObject("select count(*) from rti.activity_notifications where organization_id=?",Long.class,organization);
        setAgenda(date,0L,"",enrollment).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForList("select id,status,response_text,version,due_date from rti.activity_assignments where program_id=? order by id",program)).isEqualTo(before);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_notifications where organization_id=?",Long.class,organization)).isEqualTo(notices);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.session_schedule_history where program_id=?",Long.class,program)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=?",Long.class,second)).isEqualTo(1);
    }

    @Test void sessionAgendaSameDateRepairsMissingAssignmentsAndLateActivitiesFollowTheAgenda() throws Exception {
        agendaDates(); createAdminActivity(true,1); var date=agendaToday().plusDays(2);
        jdbcTemplate.update("insert into rti.session_schedules(organization_id,program_id,session_id,enrollment_id,scheduled_date) values(?,?,?,?,?)",organization,program,session,enrollment,date);
        setAgenda(date,0L,"",enrollment).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.session_schedule_history where program_id=?",Long.class,program)).isZero();
        var late=createAdminActivity(true,2);
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[1].id").value(late.toString()))
                .andExpect(jsonPath("$.items[1].dueDate").value(date.plusDays(3).toString()));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(otherCollaborator))).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        var copyResult=mvc.perform(post(adminPath("activities",late)+"/duplicate").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0}"))
                .andExpect(status().isCreated()).andReturn().getResponse();
        var copy=UUID.fromString(json.readTree(copyResult.getContentAsString()).path("id").asText());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=? and enrollment_id=? and due_date=?",Long.class,copy,enrollment,date.plusDays(3))).isEqualTo(1);
    }

    @Test void sessionAgendaAssignsInvitedPeopleWithoutBypassingAcceptanceAndSkipsSuspendedPeopleForNewContent() throws Exception {
        agendaDates(); var activity=createAdminActivity(true,1);
        jdbcTemplate.update("update rti.enrollments set status='INVITED' where id=?",enrollment);entityManager.clear();
        setAgenda(agendaToday().plusDays(2),null,"",enrollment).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=? and enrollment_id=?",Long.class,activity,enrollment)).isEqualTo(1);
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isNotFound());
        jdbcTemplate.update("update rti.enrollments set status='ACTIVE' where id=?",enrollment);entityManager.clear();
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
        jdbcTemplate.update("update rti.enrollments set status='SUSPENDED',suspended_from_status='ACTIVE' where id=?",enrollment);entityManager.clear();
        var late=createAdminActivity(true,2);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=?",Long.class,late)).isZero();
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isNotFound());
    }

    @Test void sessionAgendaDoesNotAssignOtherSessionsOrArchivedActivitiesAndRestorationFollowsAgenda() throws Exception {
        agendaDates(); var first=createAdminActivity(true,1); var archived=createAdminActivity(true,2);
        mvc.perform(post(adminPath("activities",archived)+"/archive").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":0,\"archived\":true}")).andExpect(status().isNoContent());
        var otherSession=uuid7(0xffa);
        jdbcTemplate.update("insert into rti.program_sessions(id,organization_id,program_id,module_id,name,position,created_at,updated_at,version) values(?,?,?,?,'Otra sesión',2,now(),now(),0)",otherSession,organization,program,module);
        mvc.perform(post(consultantPath()).header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
                .content(allBody().replace(session.toString(),otherSession.toString())))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.assignees").isEmpty());
        setAgenda(agendaToday().plusDays(2),null,"",enrollment).andExpect(status().isOk());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where program_id=?",Long.class,program)).isEqualTo(1);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where activity_id=?",Long.class,first)).isEqualTo(1);
        mvc.perform(post(adminPath("activities",archived)+"/archive").header("Authorization",token(consultant))
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":1,\"archived\":false}")).andExpect(status().isNoContent());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.activity_assignments where program_id=?",Long.class,program)).isEqualTo(2);
    }

    @Test void sessionAgendaHidesUnscheduledSessionsAndActivitiesIncludingDirectSubmission() throws Exception {
        agendaDates(); var activity=createAdminActivity(true,1);
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/me/programs/"+program+"/sessions").header("Authorization",token(collaborator))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(collaboratorPath()+"/"+activity+"/submission").header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON).content(deliverableBody(activity,collaborator,"No debe enviarse")))
                .andExpect(status().isNotFound());
        var date=agendaToday().plusDays(2);
        setAgenda(date,null,"",enrollment).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].dueDate").value(date.plusDays(3).toString()));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(otherCollaborator))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/me/programs/"+program+"/sessions").header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].scheduledDate").value(date.toString()));
        assertThat(inbox(collaborator).toString()).doesNotContain("SESSION_RESCHEDULED");
    }

    @Test void sessionAgendaReschedulesSubgroupsAndFreezesDeliveredDeadlinesWithPrivateNotification() throws Exception {
        agendaDates(); var first=createAdminActivity(true,1); var second=createAdminActivity(true,2);
        var date=agendaToday().plusDays(1);setAgenda(date,null,"",enrollment,otherEnrollment).andExpect(status().isOk());
        mvc.perform(post(collaboratorPath()+"/"+first+"/submission").header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON).content(deliverableBody(first,collaborator,"Entrega conservada")))
                .andExpect(status().isOk());
        setAgenda(date.plusDays(3),0L,"Cambio acordado con el colaborador",enrollment).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].dueDate").value(date.plusDays(3).toString()))
                .andExpect(jsonPath("$.items[1].dueDate").value(date.plusDays(6).toString()));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(otherCollaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[1].dueDate").value(date.plusDays(3).toString()));
        var notice=inbox(collaborator).path("items");
        assertThat(notice.toString()).contains("SESSION_RESCHEDULED","Cambio acordado con el colaborador");
        assertThat(inbox(otherCollaborator).toString()).doesNotContain("SESSION_RESCHEDULED");
        var noticeId=java.util.stream.StreamSupport.stream(notice.spliterator(),false).filter(n->n.path("kind").asText().equals("SESSION_RESCHEDULED")).findFirst().orElseThrow().path("id").asText();
        mvc.perform(post("/api/v1/me/notifications/"+noticeId+"/read").header("Authorization",token(otherCollaborator))).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/me/notifications/"+noticeId+"/read").header("Authorization",token(collaborator))).andExpect(status().isNoContent());
        mvc.perform(get(agendaBase()+"/sessions/"+session+"/schedule-history").param("enrollmentId",enrollment.toString()).header("Authorization",token(consultant)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.items[0].reason").value("Cambio acordado con el colaborador"));
    }

    @Test void sessionAgendaRequiresReasonVersionsAndValidDatesAndDoesNotPartiallySchedule() throws Exception {
        agendaDates();var date=agendaToday().plusDays(1);
        setAgenda(agendaToday().minusDays(1),null,"",enrollment).andExpect(status().isBadRequest());
        setAgenda(java.time.LocalDate.of(9999,12,29),null,"",enrollment).andExpect(status().isBadRequest());
        setAgenda(date,null,"",enrollment,uuid7(0xeeee)).andExpect(status().isNotFound());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.session_schedules where organization_id=?",Long.class,organization)).isZero();
        setAgenda(date,null,"",enrollment).andExpect(status().isOk());
        setAgenda(date.plusDays(1),0L,"",enrollment).andExpect(status().isBadRequest()).andExpect(jsonPath("$.errors[0].field").value("reason"));
        setAgenda(date.plusDays(1),null,"Motivo válido",enrollment).andExpect(status().isConflict());
        setAgenda(date.plusDays(1),0L,"Motivo válido",enrollment).andExpect(status().isOk());
        setAgenda(date.plusDays(2),0L,"Versión desactualizada",enrollment).andExpect(status().isConflict());
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.session_schedule_history where organization_id=?",Long.class,organization)).isEqualTo(2);
    }

    @Test void sessionAgendaAllowsDatesAndReschedulingAfterProgramEndWithIndividualDeadlines() throws Exception {
        agendaDates(); var activity=createAdminActivity(true,1);
        var date=agendaToday().plusDays(40);
        setAgenda(date,null,"",enrollment).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].dueDate").value(date.plusDays(3).toString()));
        mvc.perform(post(collaboratorPath()+"/"+activity+"/submission").header("Authorization",token(collaborator)).contentType(MediaType.APPLICATION_JSON).content(deliverableBody(activity,collaborator,"Entrega conservada")))
                .andExpect(status().isOk());
        var pending=createAdminActivity(true,2);
        setAgenda(date.plusDays(10),0L,"Cambio posterior al fin previsto",enrollment).andExpect(status().isOk())
                .andExpect(jsonPath("$.endDate").value(agendaToday().plusDays(30).toString()));
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value(activity.toString()))
                .andExpect(jsonPath("$.items[0].dueDate").value(date.plusDays(3).toString()))
                .andExpect(jsonPath("$.items[1].id").value(pending.toString()))
                .andExpect(jsonPath("$.items[1].dueDate").value(date.plusDays(13).toString()));
        assertThat(inbox(collaborator).toString()).contains("SESSION_RESCHEDULED","Cambio posterior al fin previsto");
    }

    @Test void sessionAgendaBlocksDatesBeforeProgramStartEvenWhenTheyAreInTheFuture() throws Exception {
        agendaDates();
        jdbcTemplate.update("update rti.programs set start_date=? where id=?",agendaToday().plusDays(5),program);entityManager.clear();
        setAgenda(agendaToday().plusDays(2),null,"",enrollment).andExpect(status().isBadRequest());
    }

    @Test void sessionAgendaAndProgressExcludeHrEvenWithAnEarlierAssignment() throws Exception {
        agendaDates();
        createAdminActivity(true,1);
        var date = agendaToday().plusDays(10);
        setAgenda(date,null,"",enrollment,otherEnrollment).andExpect(status().isOk());
        jdbcTemplate.update("update rti.membership_roles set role='COMPANY_ADMIN' where membership_id=?",otherMembership);
        var admin = token(consultant);
        mvc.perform(get(agendaBase()+"/session-schedules").header("Authorization",admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].participants.length()").value(1));
        setAgenda(date.plusDays(1),0L,"Reprogramar",otherEnrollment).andExpect(status().isNotFound());
        mvc.perform(get(agendaBase()+"/activity-overview").header("Authorization",token(otherCollaborator)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].assignees.length()").value(1))
                .andExpect(jsonPath("$.items[0].assignees[0].enrollmentId").value(enrollment.toString()));
    }

    @Test void sessionAgendaReadersCannotWriteAndSuspendedPeopleLoseAccess() throws Exception {
        agendaDates(); var activity=createAdminActivity(true,1);var date=agendaToday().plusDays(30);setAgenda(date,null,"",enrollment).andExpect(status().isOk());
        mvc.perform(get(collaboratorPath()).header("Authorization",token(collaborator))).andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].dueDate").value(date.plusDays(3).toString()));
        mvc.perform(get(agendaBase()+"/session-schedules")).andExpect(status().isUnauthorized());
        mvc.perform(get(agendaBase()+"/session-schedules").header("Authorization",token(collaborator))).andExpect(status().isForbidden());
        for(var role:java.util.List.of("LEADER","COMPANY_ADMIN")) {
            jdbcTemplate.update("delete from rti.membership_roles where membership_id=?",otherMembership);
            jdbcTemplate.update("insert into rti.membership_roles values(?,?)",otherMembership,role);
            var scheduleRead = mvc.perform(get(agendaBase()+"/session-schedules").header("Authorization",token(otherCollaborator)));
            if ("LEADER".equals(role)) scheduleRead.andExpect(status().isOk()).andExpect(jsonPath("$.canEdit").value(false));
            else scheduleRead.andExpect(status().isForbidden());
            mvc.perform(post(agendaBase()+"/sessions/"+session+"/schedules").header("Authorization",token(otherCollaborator)).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"scheduledDate\":\""+date+"\",\"participants\":[{\"enrollmentId\":\""+enrollment+"\",\"version\":0}]}"))
                    .andExpect(status().isForbidden());
        }
        jdbcTemplate.update("update rti.enrollments set status='SUSPENDED',suspended_from_status='ACTIVE' where id=?",enrollment);entityManager.clear();
        mvc.perform(get("/api/v1/me/programs/"+program+"/sessions").header("Authorization",token(collaborator))).andExpect(status().isNotFound());
        mvc.perform(get(agendaBase().replace(organization.toString(),uuid7(0xeeee).toString())+"/session-schedules").header("Authorization",token(consultant))).andExpect(status().isNotFound());
    }


    private String deliverableBody(UUID activity,UUID actor,String text) throws Exception {
        var evaluations=jdbcTemplate.queryForList("select id from rti.activity_evaluations where activity_id=?",UUID.class,activity);
        if(evaluations.isEmpty()) {
            var archived=jdbcTemplate.queryForObject("select archived from rti.program_activities where id=?",Boolean.class,activity);
            if(Boolean.TRUE.equals(archived))return json.writeValueAsString(java.util.Map.of("version",0,"answers",java.util.List.of(java.util.Map.of("questionId",uuid7(0xdff),"values",java.util.List.of(text)))));
            createAdminSurvey(activity);
            evaluations=jdbcTemplate.queryForList("select id from rti.activity_evaluations where activity_id=?",UUID.class,activity);
        }
        var answers=jdbcTemplate.query("select id,question_type,options from rti.activity_evaluation_questions where evaluation_id=? order by position",(row,n)->{
            var type=row.getString("question_type");
            var value=switch(type){case "OPEN_TEXT"->text.trim();case "EMOTION_MULTI_SELECT"->"Inspirado(a)";
                case "SINGLE_CHOICE_LETTERS","SINGLE_CHOICE_WORDS"->((String[])row.getArray("options").getArray())[0];default->"4";};
            return java.util.Map.of("questionId",row.getObject("id",UUID.class),"values",java.util.List.of(value));
        },evaluations.getFirst());
        var target=actor.equals(collaborator)?enrollment:otherEnrollment;
        var versions=jdbcTemplate.queryForList("select version from rti.activity_assignments where activity_id=? and enrollment_id=?",Long.class,activity,target);
        return json.writeValueAsString(java.util.Map.of("answers",answers,"version",versions.isEmpty()?0L:versions.getFirst()));
    }
    private void readyForAgenda() throws Exception {
        var activities=jdbcTemplate.queryForList("select id from rti.program_activities where session_id=? and not archived",UUID.class,session);
        if(activities.isEmpty())activities=java.util.List.of(createAdminActivity(true,1));
        for(var id:activities)if(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluations where activity_id=?",Long.class,id)==0)createAdminSurvey(id);
        jdbcTemplate.update("update rti.program_sessions set objective='Comentario de cierre' where id=?",session);
        if(jdbcTemplate.queryForObject("select count(*) from rti.activity_evaluations where session_id=?",Long.class,session)==0)
            mvc.perform(post(agendaBase()+"/sessions/"+session+"/survey").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON).content(adminSurveyBody())).andExpect(status().isOk());
        entityManager.clear();
    }

    private java.time.LocalDate agendaToday() {return java.time.LocalDate.now(java.time.ZoneId.of("America/Bogota"));}
    private void agendaDates() {jdbcTemplate.update("update rti.programs set start_date=?,end_date=? where id=?",agendaToday(),agendaToday().plusDays(30),program);entityManager.clear();}
    private String agendaBase(){return "/api/v1/organizations/"+organization+"/programs/"+program;}
    private org.springframework.test.web.servlet.ResultActions setAgenda(java.time.LocalDate date,Long version,String reason,UUID... selected) throws Exception {
        readyForAgenda();
        var targets=java.util.Arrays.stream(selected).map(id->version==null?java.util.Map.of("enrollmentId",id.toString()):java.util.Map.of("enrollmentId",id.toString(),"version",version)).toList();
        var result=mvc.perform(post(agendaBase()+"/sessions/"+session+"/schedules").header("Authorization",token(consultant)).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("scheduledDate",date.toString(),"participants",targets,"reason",reason))));
        entityManager.clear();return result;
    }
    private String body() {
        return "{\"sessionId\":\"" + session + "\",\"title\":\" Reflexión inicial \","
                + "\"instructions\":\"Describe tu punto de partida.\","
                + "\"youtubeUrl\":\"https://youtu.be/dQw4w9WgXcQ\",\"position\":1}";
    }
    private String allBody() {
        return "{\"sessionId\":\"" + session + "\",\"title\":\"Reflexión general\","
                + "\"instructions\":\"Describe tu avance.\",\"youtubeUrl\":null,\"position\":1}";
    }
    private String surveyResponseBody(tools.jackson.databind.JsonNode evaluation) {
        return "{\"version\":0,\"answers\":["
                + "{\"questionId\":\"" + evaluation.path("questions").get(0).path("id").asText() + "\",\"values\":[\"4\"]},"
                + "{\"questionId\":\"" + evaluation.path("questions").get(1).path("id").asText() + "\",\"values\":[\"5\"]},"
                + "{\"questionId\":\"" + evaluation.path("questions").get(2).path("id").asText() + "\",\"values\":[\"Aprendí a reconocer mis fortalezas.\"]},"
                + "{\"questionId\":\"" + evaluation.path("questions").get(3).path("id").asText() + "\",\"values\":[\"Inspirado(a)\",\"Reflexivo(a)\"]}]}";
    }
    private String token(UUID userId) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(TEST_COGNITO_ISSUER).subject("cognito-" + userId)
                .issuedAt(now).expiresAt(now.plusSeconds(300)).claim("token_use", "access")
                .claim("client_id", TEST_COGNITO_CLIENT_ID).build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();
    }
}

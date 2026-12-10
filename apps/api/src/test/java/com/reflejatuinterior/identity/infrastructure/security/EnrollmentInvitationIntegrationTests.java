package com.reflejatuinterior.identity.infrastructure.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.reflejatuinterior.PostgreSqlIntegrationTestSupport;
import com.reflejatuinterior.identity.CollaboratorInvitations.Account;
import com.reflejatuinterior.identity.CollaboratorInvitations.DeliveryUnavailable;
import com.reflejatuinterior.identity.CollaboratorInvitations.Person;
import com.reflejatuinterior.identity.application.InvitationGateway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Real JWT verification, module services, PostgreSQL constraints and committed delivery state.
 * Only the external Cognito/SES boundary is mocked; no live account or email is created. */
@AutoConfigureMockMvc
@Import(CognitoAuthenticationIntegrationTests.JwtTestConfiguration.class)
class EnrollmentInvitationIntegrationTests extends PostgreSqlIntegrationTestSupport {
    private final UUID organization = uuid7(0xa01), other = uuid7(0xa02), actor = uuid7(0xa03);
    private final UUID actorMembership = uuid7(0xa04), program = uuid7(0xa05), foreignProgram = uuid7(0xa06);
    private final UUID existingUser = uuid7(0xa07), existingMembership = uuid7(0xa08);
    private static final String EMAIL = "participant-010@example.test";
    private static final String SUBJECT = "rti-010-test-participant-010@example.test";

    @Autowired MockMvc mvc;
    @Autowired JwtEncoder encoder;
    @Autowired ObjectMapper json;
    @MockitoBean InvitationGateway gateway;
    private String consultant;

    @BeforeEach void setup() {
        cleanup();
        insertOrganization(organization);
        insertOrganization(other);
        insertUser(actor);
        insertMembership(actorMembership, organization, actor);
        actorRole("CONSULTANT");
        insertProgram(program, organization);
        insertProgram(foreignProgram, other);
        consultant = token("cognito-" + actor);
        when(gateway.provision(any(Person.class))).thenAnswer(invocation -> {
            Person person = invocation.getArgument(0);
            return new Account("rti-010-test-" + person.email(), person.email(), true);
        });
        when(gateway.sendInvitation(any())).thenReturn("test-ses-message-id");
    }

    @AfterEach void cleanup() {
        // This connection belongs exclusively to the disposable Testcontainers database.
        // Restrict deletion to this suite's two organizations and canonical test subjects.
        migratorJdbcTemplate().update("delete from rti.enrollment_changes where organization_id in (?, ?)", organization, other);
        migratorJdbcTemplate().update("delete from rti.enrollments where organization_id in (?, ?)", organization, other);
        migratorJdbcTemplate().update("delete from rti.user_invitations where organization_id in (?, ?)", organization, other);
        migratorJdbcTemplate().update("delete from rti.programs where organization_id in (?, ?)", organization, other);
        jdbcTemplate.update("delete from rti.membership_roles where membership_id in "
                + "(select id from rti.organization_memberships where organization_id in (?, ?))", organization, other);
        jdbcTemplate.update("delete from rti.organization_memberships where organization_id in (?, ?)", organization, other);
        jdbcTemplate.update("delete from rti.users where id in (?, ?) or cognito_subject like 'rti-010-test-%'", actor, existingUser);
        jdbcTemplate.update("delete from rti.organizations where id in (?, ?)", organization, other);
    }

    @Test void preparesAHiddenInvitationWithoutMailAndStartsValidityOnlyOnExplicitSend() throws Exception {
        Instant before = Instant.now();
        var response = create(organization, program, valid(EMAIL)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.organizationId").value(organization.toString()))
                .andExpect(jsonPath("$.programId").value(program.toString()))
                .andExpect(jsonPath("$.status").value("INVITED"))
                .andExpect(jsonPath("$.participant.email").value(EMAIL))
                .andExpect(jsonPath("$.participant.firstName").value("Ana"))
                .andExpect(jsonPath("$.invitation.role").value("COLLABORATOR"))
                .andExpect(jsonPath("$.invitation.status").value("DRAFT"))
                .andExpect(jsonPath("$.invitation.deliveryStatus").value("PENDING"))
                .andExpect(jsonPath("$.invitation.expiresAt").isEmpty())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().exists("X-Request-ID")).andReturn().getResponse();
        var enrollment = json.readTree(response.getContentAsString());
        assertThat(id(enrollment).version()).isEqualTo(7);
        assertThat(invitation(enrollment).version()).isEqualTo(7);
        assertState("user_invitations", invitation(enrollment), "DRAFT");
        verify(gateway, never()).sendWelcomeIfRequired(any());
        verify(gateway, never()).sendInvitation(any());
        mvc.perform(get("/api/v1/invitations").header("Authorization", token(SUBJECT)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(0))
                .andExpect(jsonPath("$.items.length()").value(0));
        accept(enrollment, SUBJECT).andExpect(status().isNotFound());
        // Prepared registrations can wait longer than the old seven-day expiration.
        jdbcTemplate.update("update rti.user_invitations set created_at=now()-interval '14 days' where id=?", invitation(enrollment));
        send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(1))
                .andExpect(header().string("Cache-Control", "no-store"));
        assertThat(jdbcTemplate.queryForObject("select expires_at from rti.user_invitations where id=?", java.sql.Timestamp.class, invitation(enrollment))).isNull();
        assertPending(enrollment);
        assertThat(roles(membership(enrollment))).containsExactly("COLLABORATOR");
        assertThat(jdbcTemplate.queryForObject("select cognito_subject from rti.users where id=?", String.class, user(enrollment)))
                .isEqualTo(SUBJECT);
        assertThat(migratorJdbcTemplate().queryForObject("select version from rti.enrollments where id=?", Long.class, id(enrollment))).isZero();
        mvc.perform(get("/api/v1/me").header("Authorization", token(SUBJECT))).andExpect(status().isForbidden());
        verify(gateway).sendWelcomeIfRequired(any());
        verify(gateway).sendInvitation(any());
    }

    @ParameterizedTest @ValueSource(strings = {"LEADER", "COMPANY_ADMIN"})
    void grantsTheSelectedOrganizationRoleOnlyWhenTheInvitationIsAccepted(String role) throws Exception {
        var enrollment = json.readTree(create(organization, program, valid(EMAIL, role)).andExpect(status().isCreated())
                .andExpect(jsonPath("$.invitation.role").value(role))
                .andReturn().getResponse().getContentAsString());
        assertThat(jdbcTemplate.queryForObject("select invited_role from rti.user_invitations where id=?", String.class,
                invitation(enrollment))).isEqualTo(role);
        assertThat(roles(membership(enrollment))).containsExactly(role);
        send(organization, program).andExpect(status().isOk());
        assertPending(enrollment);

        accept(enrollment, SUBJECT).andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value(role));
        assertThat(roles(membership(enrollment))).containsExactly(role);
        mvc.perform(get("/api/v1/me").header("Authorization", token(SUBJECT)).param("organizationId", organization.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value(role));
        // HR can consult enrollments without receiving invitation administration data.
        mvc.perform(get("/api/v1/organizations/" + organization + "/programs/" + program)
                        .header("Authorization", token(SUBJECT)))
                .andExpect(status().isOk());
        var list = mvc.perform(get(path(organization, program)).header("Authorization", token(SUBJECT)));
        if ("COMPANY_ADMIN".equals(role)) list.andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty())
                .andExpect(jsonPath("$.totalElements").value(0));
        else list.andExpect(status().isForbidden());
    }

    @ParameterizedTest @ValueSource(strings = {"CONSULTANT", "SUPER_ADMIN", "HR"})
    void rejectsRolesOutsideTheInviteableAllowlist(String role) throws Exception {
        create(organization, program, valid(EMAIL, role)).andExpect(status().isBadRequest());
        assertThat(count("enrollments")).isZero();
        verifyNoInteractions(gateway);
    }

    @Test void listsOnlyTheRequestedProgramsParticipantsWithPagination() throws Exception {
        var first = enroll(EMAIL);
        var second = enroll("second-010@example.test");
        var thirdProgram = uuid7(0xa09);
        insertProgram(thirdProgram, organization);
        create(organization, thirdProgram, valid("third-010@example.test")).andExpect(status().isCreated());
        mvc.perform(get(path(organization, program)).header("Authorization", consultant).param("size", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id(second).toString()))
                .andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(header().string("Cache-Control", "no-store"));
        mvc.perform(get(path(organization, program)).header("Authorization", consultant).param("size", "1").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].id").value(id(first).toString()));
    }

    @Test void duplicateEnrollmentReturns409WithoutAnotherInvitationOrEmail() throws Exception {
        enroll(EMAIL);
        clearInvocations(gateway);
        create(organization, program, valid(EMAIL)).andExpect(status().isConflict());
        assertThat(count("enrollments")).isEqualTo(1);
        assertThat(count("user_invitations")).isEqualTo(1);
        verify(gateway, never()).sendInvitation(any());
        verify(gateway, never()).sendWelcomeIfRequired(any());
    }

    @Test void everyEnrollmentAndInvitationOperationRequiresAnAccessToken() throws Exception {
        mvc.perform(get(path(organization, program))).andExpect(status().isUnauthorized());
        mvc.perform(post(path(organization, program)).contentType(MediaType.APPLICATION_JSON).content(valid(EMAIL)))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/invitations")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/invitations/" + uuid7(0xa10) + "/accept")).andExpect(status().isUnauthorized());
        mvc.perform(post(path(organization, program) + "/" + uuid7(0xa10) + "/invitation-delivery"))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(path(organization, program) + "/invitation-delivery")).andExpect(status().isUnauthorized());
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest @ValueSource(strings = {"COMPANY_ADMIN", "LEADER", "COLLABORATOR", "SUPER_ADMIN"})
    void hrCanListParticipantsButOnlyConsultantsCanCreateOrSend(String role) throws Exception {
        actorRole(role);
        create(organization, program, valid(EMAIL)).andExpect(status().isForbidden());
        var list = mvc.perform(get(path(organization, program)).header("Authorization", consultant));
        if ("COMPANY_ADMIN".equals(role)) list.andExpect(status().isOk());
        else list.andExpect(status().isForbidden());
        send(organization, program).andExpect(status().isForbidden());
        verifyNoInteractions(gateway);
    }

    @Test void wrongTenantUnknownProgramAndUnknownOrganizationReturn404BeforeCognito() throws Exception {
        create(organization, foreignProgram, valid(EMAIL)).andExpect(status().isNotFound());
        create(other, foreignProgram, valid(EMAIL)).andExpect(status().isNotFound());
        create(organization, uuid7(0xa99), valid(EMAIL)).andExpect(status().isNotFound());
        create(uuid7(0xa98), foreignProgram, valid(EMAIL)).andExpect(status().isNotFound());
        mvc.perform(get(path(organization, foreignProgram)).header("Authorization", consultant)).andExpect(status().isNotFound());
        assertThat(count("enrollments")).isZero();
        verifyNoInteractions(gateway);
    }

    @Test void consultantPermissionsAreNotCombinedAcrossOrganizationsOrTakenFromTokenClaims() throws Exception {
        var anotherMembership = uuid7(0xa11);
        insertMembership(anotherMembership, other, actor);
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'COLLABORATOR')", anotherMembership);
        create(other, foreignProgram, valid(EMAIL)).andExpect(status().isForbidden());
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest @ValueSource(strings = {"SUSPENDED", "REVOKED", "PENDING"})
    void consultantMembershipRevocationIsEffectiveWithTheSameToken(String state) throws Exception {
        jdbcTemplate.update("update rti.organization_memberships set status=? where id=?", state, actorMembership);
        create(organization, program, valid(EMAIL)).andExpect(status().isNotFound());
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest @ValueSource(strings = {"SUSPENDED", "DEACTIVATED"})
    void anInactiveTenantCannotBeUsed(String state) throws Exception {
        jdbcTemplate.update("update rti.organizations set status=? where id=?", state, organization);
        create(organization, program, valid(EMAIL)).andExpect(status().isNotFound());
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest @ValueSource(strings = {"{}", "{", "{\"email\":\"invalid\",\"firstName\":\"Ana\",\"lastName\":\"Gómez\"}",
            "{\"email\":\"valid@example.test\",\"firstName\":\" \",\"lastName\":\"Gómez\"}"})
    void validationErrorsDoNotProvisionOrPersist(String input) throws Exception {
        create(organization, program, input).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"));
        assertThat(count("enrollments")).isZero();
        verifyNoInteractions(gateway);
    }

    @ParameterizedTest @ValueSource(strings = {"page=-1", "size=101", "size=0", "page=2147483647&size=100"})
    void enrollmentAndOwnedInvitationListsRejectInvalidPagination(String query) throws Exception {
        mvc.perform(get(path(organization, program) + "?" + query).header("Authorization", consultant))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v1/invitations?" + query).header("Authorization", consultant))
                .andExpect(status().isBadRequest());
    }

    @Test void authenticatedAcceptanceAtomicallyActivatesOnlyTheInvitedAccess() throws Exception {
        var enrollment = enroll(EMAIL);
        accept(enrollment, SUBJECT).andExpect(status().isOk())
                .andExpect(jsonPath("$.invitationId").value(invitation(enrollment).toString()))
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.enrollmentId").value(id(enrollment).toString()))
                .andExpect(jsonPath("$.enrollmentStatus").value("ACTIVE"));
        assertState("users", user(enrollment), "ACTIVE");
        assertState("organization_memberships", membership(enrollment), "ACTIVE");
        assertState("enrollments", id(enrollment), "ACTIVE");
        assertState("user_invitations", invitation(enrollment), "ACCEPTED");
        mvc.perform(get("/api/v1/me").header("Authorization", token(SUBJECT)).param("organizationId", organization.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.roles[0]").value("COLLABORATOR"));
        // Acceptance does not grant the consultant's participant-management permission.
        mvc.perform(get(path(organization, program)).header("Authorization", token(SUBJECT))).andExpect(status().isForbidden());
    }

    @Test void invitationOwnershipUsesCanonicalSubjectNotAnEmailOrClaimSuppliedByTheCaller() throws Exception {
        var enrollment = enroll(EMAIL);
        accept(enrollment, "cognito-" + actor).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/invitations").header("Authorization", token("cognito-" + actor)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());
        assertPending(enrollment);
    }

    @Test void merelyListingOwnedInvitationsDoesNotActivateTheUserOrMembership() throws Exception {
        var enrollment = enroll(EMAIL);
        enroll("other-010@example.test");
        mvc.perform(get("/api/v1/invitations").header("Authorization", token(SUBJECT)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].id").value(invitation(enrollment).toString()))
                .andExpect(jsonPath("$.items[0].organizationId").value(organization.toString()))
                .andExpect(jsonPath("$.items[0].programId").value(program.toString()))
                .andExpect(header().string("Cache-Control", "no-store"));
        assertPending(enrollment);
    }

    @Test void oldInvitationRemainsAcceptableAfterItsFormerExpiration() throws Exception {
        var enrollment = enroll(EMAIL);
        expire(enrollment);
        accept(enrollment, SUBJECT).andExpect(status().isOk());
        assertState("enrollments",id(enrollment),"ACTIVE");
    }

    @Test void repeatedAcceptanceIsIdempotentButCannotRestoreARevokedMembership() throws Exception {
        var enrollment = enroll(EMAIL);
        accept(enrollment, SUBJECT).andExpect(status().isOk());
        long version = migratorJdbcTemplate().queryForObject("select version from rti.enrollments where id=?", Long.class, id(enrollment));
        accept(enrollment, SUBJECT).andExpect(status().isOk());
        assertThat(migratorJdbcTemplate().queryForObject("select version from rti.enrollments where id=?", Long.class, id(enrollment))).isEqualTo(version);
        jdbcTemplate.update("update rti.organization_memberships set status='REVOKED' where id=?", membership(enrollment));
        accept(enrollment, SUBJECT).andExpect(status().isConflict());
        assertState("organization_memberships", membership(enrollment), "REVOKED");
    }

    @Test void anExistingActiveUsersProfileAndRolesArePreservedUntilExplicitAcceptance() throws Exception {
        existingParticipant("ACTIVE", "ACTIVE");
        jdbcTemplate.update("insert into rti.membership_roles values (?, 'COMPANY_ADMIN')", existingMembership);
        when(gateway.provision(any(Person.class))).thenReturn(new Account(SUBJECT, EMAIL, false));
        var enrollment = enroll(EMAIL);
        assertThat(user(enrollment)).isEqualTo(existingUser);
        assertThat(membership(enrollment)).isEqualTo(existingMembership);
        assertState("users", existingUser, "ACTIVE");
        assertState("organization_memberships", existingMembership, "ACTIVE");
        assertState("enrollments", id(enrollment), "INVITED");
        assertThat(roles(existingMembership)).containsExactly("COMPANY_ADMIN");
        assertThat(jdbcTemplate.queryForObject("select first_name from rti.users where id=?", String.class, existingUser)).isEqualTo("Existing");
        assertThat(jdbcTemplate.queryForObject("select last_name from rti.users where id=?", String.class, existingUser)).isEqualTo("Profile");
        accept(enrollment, SUBJECT).andExpect(status().isOk());
        assertThat(roles(existingMembership)).containsExactly("COLLABORATOR", "COMPANY_ADMIN");
    }

    @ParameterizedTest @ValueSource(strings = {"SUSPENDED", "DEACTIVATED"})
    void cannotInviteOrReactivateASuspendedOrDeactivatedUser(String state) throws Exception {
        existingParticipant(state, "ACTIVE");
        create(organization, program, valid(EMAIL)).andExpect(status().isForbidden());
        assertState("users", existingUser, state);
        assertThat(count("enrollments")).isZero();
        verify(gateway, never()).sendInvitation(any());
    }

    @ParameterizedTest @ValueSource(strings = {"SUSPENDED", "REVOKED"})
    void cannotInviteOrReactivateASuspendedOrRevokedMembership(String state) throws Exception {
        existingParticipant("ACTIVE", state);
        create(organization, program, valid(EMAIL)).andExpect(status().isConflict());
        assertState("organization_memberships", existingMembership, state);
        assertThat(count("enrollments")).isZero();
        verify(gateway, never()).sendInvitation(any());
    }

    @Test void reuseIsByCognitoSubjectAndDoesNotRelinkAnExistingUserWithTheSameEmail() throws Exception {
        existingParticipant("ACTIVE", "ACTIVE");
        jdbcTemplate.update("update rti.users set cognito_subject='rti-010-test-different-canonical-subject' where id=?", existingUser);
        create(organization, program, valid(EMAIL)).andExpect(status().isConflict());
        assertThat(count("enrollments")).isZero();
        assertThat(jdbcTemplate.queryForObject("select cognito_subject from rti.users where id=?", String.class, existingUser))
                .isEqualTo("rti-010-test-different-canonical-subject");
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.users where cognito_subject=?", Long.class, SUBJECT)).isZero();
    }

    @Test void deliveryFailurePreservesCommittedEnrollmentAndRetryDoesNotDuplicateOrExtendValidity() throws Exception {
        when(gateway.sendInvitation(any())).thenThrow(new DeliveryUnavailable());
        var saved = enroll(EMAIL);
        assertPending(saved);
        doReturn("retried-ses-message-id").when(gateway).sendInvitation(any());
        retry(saved, organization, program).andExpect(status().isOk())
                .andExpect(jsonPath("$.invitation.deliveryStatus").value("SENT"))
                .andExpect(jsonPath("$.invitation.expiresAt").isEmpty());
        assertThat(count("enrollments")).isEqualTo(1);
        assertThat(count("user_invitations")).isEqualTo(1);
        verify(gateway, times(1)).sendWelcomeIfRequired(any());
        verify(gateway, times(2)).sendInvitation(any());
    }

    @Test void combinedWelcomeSendsOneInvitationAndIsNotSentAgainOnRetry() throws Exception {
        when(gateway.sendWelcomeIfRequired(any())).thenReturn("cognito:request-id");
        var enrollment = enroll(EMAIL);
        assertThat(enrollment.path("invitation").path("deliveryStatus").asText()).isEqualTo("SENT");
        retry(enrollment, organization, program).andExpect(status().isOk());
        verify(gateway, times(1)).sendWelcomeIfRequired(any());
        verify(gateway, never()).sendInvitation(any());
    }

    @Test void credentialsDeliveryFailureRemainsRecoverableWithoutPretendingAnInvitationWasSent() throws Exception {
        when(gateway.sendWelcomeIfRequired(any())).thenThrow(new DeliveryUnavailable());
        var enrollment = enroll(EMAIL);
        assertThat(enrollment.path("invitation").path("deliveryStatus").asText()).isEqualTo("FAILED");
        assertPending(enrollment);
        verify(gateway, never()).sendInvitation(any());
    }

    @Test void deliveryRetryIsTenantScopedAndDoesNotSendAnAlreadyDeliveredInvitationAgain() throws Exception {
        var enrollment = enroll(EMAIL);
        clearInvocations(gateway);
        retry(enrollment, other, foreignProgram).andExpect(status().isNotFound());
        retry(enrollment, organization, foreignProgram).andExpect(status().isNotFound());
        retry(enrollment, organization, program).andExpect(status().isOk());
        verifyNoInteractions(gateway);
    }

    @Test void suspendingAccessBetweenInvitationAndAcceptanceCannotBeBypassed() throws Exception {
        var enrollment = enroll(EMAIL);
        jdbcTemplate.update("update rti.users set status='SUSPENDED' where id=?", user(enrollment));
        accept(enrollment, SUBJECT).andExpect(status().isForbidden());
        assertState("users", user(enrollment), "SUSPENDED");
        assertState("organization_memberships", membership(enrollment), "PENDING");
        assertState("enrollments", id(enrollment), "INVITED");
        assertState("user_invitations", invitation(enrollment), "PENDING");
    }

    @Test void acceptingOneProgramsInvitationDoesNotActivateAnotherEnrollment() throws Exception {
        var first = enroll(EMAIL);
        var secondProgram = uuid7(0xa12);
        insertProgram(secondProgram, organization);
        var second = json.readTree(create(organization, secondProgram, valid(EMAIL)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        accept(first, SUBJECT).andExpect(status().isOk());
        assertState("enrollments", id(first), "ACTIVE");
        assertState("enrollments", id(second), "INVITED");
        assertState("user_invitations", invitation(second), "DRAFT");
    }

    @ParameterizedTest @ValueSource(strings = {"COMPLETED", "CANCELLED"})
    void closedProgramRefusesNewInvitationsDeliveryAndPendingAcceptance(String terminal) throws Exception {
        var enrollment = enroll(EMAIL);
        var statusPath = "/api/v1/organizations/" + organization + "/programs/" + program + "/status";
        mvc.perform(post(statusPath).header("Authorization", consultant).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"ACTIVE\",\"version\":0}"))
                .andExpect(status().isOk());
        mvc.perform(post(statusPath).header("Authorization", consultant).contentType(MediaType.APPLICATION_JSON)
                .content("{\"status\":\"" + terminal + "\",\"version\":1}"))
                .andExpect(status().isOk());
        clearInvocations(gateway);

        create(organization, program, valid("another-010@example.test"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        retry(enrollment, organization, program)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        send(organization, program).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));
        accept(enrollment, SUBJECT)
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PROGRAM_READ_ONLY"));

        assertPending(enrollment);
        assertThat(count("enrollments")).isEqualTo(1);
        verifyNoInteractions(gateway);
    }

    @Test void revocationInvalidatesTheOldLinkAndReinstatementRequiresAFreshAcceptedInvitation() throws Exception {
        var first=enroll(EMAIL);
        change(first,0,"REVOKE").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WITHDRAWN")).andExpect(jsonPath("$.invitation.status").value("REVOKED"));
        accept(first,SUBJECT).andExpect(status().isConflict());
        retry(first,organization,program).andExpect(status().isConflict());
        clearInvocations(gateway);
        var fresh=json.readTree(change(first,1,"REINSTATE").andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INVITED")).andExpect(jsonPath("$.version").value(2))
                .andExpect(jsonPath("$.invitation.status").value("DRAFT"))
                .andExpect(jsonPath("$.invitation.deliveryStatus").value("PENDING")).andReturn().getResponse().getContentAsString());
        assertThat(invitation(fresh)).isNotEqualTo(invitation(first));
        verifyNoInteractions(gateway);
        send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(1));
        assertPending(fresh);
        verify(gateway,never()).provision(any());
        verify(gateway).sendInvitation(any());
        accept(first,SUBJECT).andExpect(status().isConflict());
        mvc.perform(get("/api/v1/invitations").header("Authorization",token(SUBJECT)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items[0].programId").value(program.toString()))
                .andExpect(jsonPath("$.items[1].programId").value(program.toString()));
        accept(fresh,SUBJECT).andExpect(status().isOk());
        assertState("enrollments",id(first),"ACTIVE");
        mvc.perform(get(path(organization,program)+"/"+id(first)+"/history").header("Authorization",consultant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.items[0].action").value("ACCEPTED"));
    }

    @Test void formerExpirationDoesNotRequireAReplacementInvitation() throws Exception {
        var first=enroll(EMAIL); expire(first);
        change(first,0,"REINSTATE").andExpect(status().isConflict());
        accept(first,SUBJECT).andExpect(status().isOk());
        assertThat(count("user_invitations")).isEqualTo(1);
        assertThat(count("enrollments")).isEqualTo(1);
    }

    @Test void changingOrganizationRoleUpdatesAllUnacceptedInvitationsAndPreventsObsoleteRoleRegrant() throws Exception {
        var first=enroll(EMAIL);
        var secondProgram=uuid7(0xa20); insertProgram(secondProgram,organization);
        var second=json.readTree(create(organization,secondProgram,valid(EMAIL)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
        long version=first.path("access").path("version").asLong();
        mvc.perform(post(path(organization,program)+"/"+id(first)+"/administration").header("Authorization",consultant)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("version",0,"action","CHANGE_ROLE",
                        "reason","Responsable de personas","confirmed",true,"role","COMPANY_ADMIN","roleVersion",version))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.invitation.role").value("COMPANY_ADMIN"));
        send(organization, secondProgram).andExpect(status().isOk());
        accept(second,SUBJECT).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("COMPANY_ADMIN"));
        accept(first,SUBJECT).andExpect(status().isOk()).andExpect(jsonPath("$.role").value("COMPANY_ADMIN"));
        assertThat(roles(membership(first))).containsExactly("COMPANY_ADMIN");
        mvc.perform(get(path(organization,secondProgram)+"/"+id(second)+"/history").header("Authorization",consultant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test void withdrawnAcceptedInvitationCannotBeReplayedAndReinstatementDoesNotReactivateGlobalMembership() throws Exception {
        var first=enroll(EMAIL); accept(first,SUBJECT).andExpect(status().isOk());
        change(first,1,"WITHDRAW").andExpect(status().isOk());
        accept(first,SUBJECT).andExpect(status().isConflict());
        jdbcTemplate.update("update rti.organization_memberships set status='SUSPENDED' where id=?",membership(first));
        change(first,2,"REINSTATE").andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("PARTICIPANT_IDENTITY_DISABLED"));
        assertState("enrollments",id(first),"WITHDRAWN");
        assertState("organization_memberships",membership(first),"SUSPENDED");
    }

    @Test void revocationClearsAnOutstandingDeliveryLeaseWithoutDeletingTheInvitation() throws Exception {
        var first=enroll(EMAIL);
        jdbcTemplate.update("update rti.user_invitations set delivery_status='SENDING', delivery_attempt_id=?, delivery_lease_until=now()+interval '5 minutes' where id=?",
                UUID.randomUUID(),invitation(first));
        change(first,0,"REVOKE").andExpect(status().isOk()).andExpect(jsonPath("$.invitation.deliveryStatus").value("FAILED"));
        assertThat(jdbcTemplate.queryForObject("select delivery_attempt_id is null and delivery_lease_until is null from rti.user_invitations where id=?",Boolean.class,invitation(first))).isTrue();
        assertThat(count("user_invitations")).isEqualTo(1);
    }

    @Test void administrationAndHistoryCannotCrossTenantOrProgramBoundariesAndHistoryIsPaged() throws Exception {
        var first=enroll(EMAIL);
        mvc.perform(post(path(other,foreignProgram)+"/"+id(first)+"/administration").header("Authorization",consultant)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("version",0,"action","REVOKE","reason","Incorrecto","confirmed",true))))
                .andExpect(status().isNotFound());
        mvc.perform(get(path(organization,foreignProgram)+"/"+id(first)+"/history").header("Authorization",consultant)).andExpect(status().isNotFound());
        mvc.perform(get(path(other,foreignProgram)+"/"+id(first)+"/history").header("Authorization",consultant)).andExpect(status().isNotFound());
        change(first,0,"REVOKE").andExpect(status().isOk());
        mvc.perform(get(path(organization,program)+"/"+id(first)+"/history?size=1").header("Authorization",consultant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(2)).andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].action").value("REVOKE")).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get(path(organization,program)+"/"+id(first)+"/history?size=1&page=1").header("Authorization",consultant))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].action").value("INVITED"));
        mvc.perform(get(path(organization,program)+"/"+id(first)+"/history?size=101").header("Authorization",consultant)).andExpect(status().isBadRequest());
    }

    private ResultActions change(JsonNode enrollment,long version,String action) throws Exception {
        return mvc.perform(post(path(organization,program)+"/"+id(enrollment)+"/administration").header("Authorization",consultant)
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("version",version,"action",action,"reason","Cambio de prueba","confirmed",true))));
    }

    @Test void batchSendsTheWholeProgramBeyondOnePageAndDoesNotResendConfirmedEmails() throws Exception {
        for (int index = 0; index < 23; index++) register("batch-010-" + index + "@example.test");
        create(organization, foreignProgram, valid("foreign-010@example.test")).andExpect(status().isNotFound());
        var otherProgram = uuid7(0xa30); insertProgram(otherProgram, organization);
        create(organization, otherProgram, valid("another-program-010@example.test")).andExpect(status().isCreated());
        verify(gateway, never()).sendWelcomeIfRequired(any());
        verify(gateway, never()).sendInvitation(any());
        send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(23))
                .andExpect(jsonPath("$.failed").value(0)).andExpect(jsonPath("$.inProgress").value(0));
        verify(gateway, times(23)).sendWelcomeIfRequired(any());
        verify(gateway, times(23)).sendInvitation(any());
        clearInvocations(gateway);
        send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(0))
                .andExpect(jsonPath("$.skipped").value(23));
        send(other, foreignProgram).andExpect(status().isNotFound());
        send(organization, foreignProgram).andExpect(status().isNotFound());
        verifyNoInteractions(gateway);
        assertThat(jdbcTemplate.queryForObject("select count(*) from rti.user_invitations where organization_id=? and status='DRAFT'", Long.class, organization)).isEqualTo(1);
    }

    @Test void partialBatchFailureIsRecoverableAndRetrySendsOnlyTheFailedRecipient() throws Exception {
        var failedRecipient = register(EMAIL); register("second-010@example.test"); register("third-010@example.test");
        when(gateway.sendInvitation(any())).thenAnswer(call -> {
            com.reflejatuinterior.identity.CollaboratorInvitations.Invitation invitation = call.getArgument(0);
            if (EMAIL.equals(invitation.email())) throw new DeliveryUnavailable();
            return "accepted-by-provider";
        });
        send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(2))
                .andExpect(jsonPath("$.failed").value(1))
                .andExpect(jsonPath("$.failures.length()").value(1))
                .andExpect(jsonPath("$.failures[0].enrollmentId").value(id(failedRecipient).toString()))
                .andExpect(jsonPath("$.failures[0].email").value(EMAIL));
        assertThat(count("enrollments")).isEqualTo(3);
        clearInvocations(gateway);
        doReturn("recovered").when(gateway).sendInvitation(any());
        send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.failed").value(0)).andExpect(jsonPath("$.skipped").value(2))
                .andExpect(jsonPath("$.failures.length()").value(0));
        verify(gateway, never()).sendWelcomeIfRequired(any());
        verify(gateway).sendInvitation(any());
    }

    @Test void batchSkipsExpiredRevokedAndDisabledRegistrations() throws Exception {
        var expired = enroll(EMAIL); expire(expired);
        var revoked = register("revoked-010@example.test");
        change(revoked, 0, "REVOKE").andExpect(status().isOk());
        var disabled = register("disabled-010@example.test");
        jdbcTemplate.update("update rti.users set status='SUSPENDED' where id=?", user(disabled));
        register("enabled-010@example.test");
        clearInvocations(gateway);
        send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(1))
                .andExpect(jsonPath("$.skipped").value(2));
        verify(gateway).sendInvitation(any());
        assertState("user_invitations", invitation(revoked), "REVOKED");
        assertState("user_invitations", invitation(disabled), "DRAFT");
    }

    @Test void concurrentBatchRequestsShareTheInvitationLease() throws Exception {
        register(EMAIL);
        var entered = new java.util.concurrent.CountDownLatch(1);
        var release = new java.util.concurrent.CountDownLatch(1);
        when(gateway.sendInvitation(any())).thenAnswer(call -> {
            entered.countDown();
            if (!release.await(15, java.util.concurrent.TimeUnit.SECONDS)) throw new DeliveryUnavailable();
            return "only-one-send";
        });
        try (var executor = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var first = executor.submit(() -> send(organization, program).andExpect(status().isOk())
                    .andExpect(jsonPath("$.sent").value(1)));
            try {
                assertThat(entered.await(15, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                send(organization, program).andExpect(status().isOk()).andExpect(jsonPath("$.sent").value(0))
                        .andExpect(jsonPath("$.inProgress").value(1));
            } finally { release.countDown(); }
            first.get(15, java.util.concurrent.TimeUnit.SECONDS);
        }
        verify(gateway).sendInvitation(any());
        verify(gateway).sendWelcomeIfRequired(any());
    }

    private JsonNode register(String email) throws Exception {
        return json.readTree(create(organization, program, valid(email)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString());
    }

    @ParameterizedTest @ValueSource(strings={"COLLABORATOR","LEADER","COMPANY_ADMIN"})
    void individualWelcomeCanBeSentFirstAndRepeatedWithoutWaitingForAllInviteableRoles(String role) throws Exception {
        var e=json.readTree(create(organization,program,valid(EMAIL,role)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        when(gateway.welcomeAvailable(any())).thenReturn(true);
        when(gateway.resendWelcome(any())).thenReturn("cognito:new-credentials");
        var route=path(organization,program)+"/"+id(e)+"/welcome";
        mvc.perform(get(route).header("Authorization",consultant)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.available").value(true));
        mvc.perform(post(route).header("Authorization",consultant).contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":false}"))
            .andExpect(status().isBadRequest());
        for(int i=0;i<2;i++) mvc.perform(post(route).header("Authorization",consultant).contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.invitation.deliveryStatus").value("SENT"))
            .andExpect(jsonPath("$.invitation.expiresAt").isEmpty()).andExpect(jsonPath("$.status").value("INVITED"));
        verify(gateway,times(2)).resendWelcome(any());
        verify(gateway,never()).sendInvitation(any());
        assertThat(count("enrollments")).isEqualTo(1);
        when(gateway.welcomeAvailable(any())).thenReturn(false);
        when(gateway.resendWelcome(any())).thenThrow(new com.reflejatuinterior.identity.CollaboratorInvitations.Conflict());
        mvc.perform(get(route).header("Authorization",consultant)).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false));
        mvc.perform(post(route).header("Authorization",consultant).contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}"))
            .andExpect(status().isConflict());
    }

    @Test void welcomeIsScopedAndRestrictedBeforeAnyCognitoCall() throws Exception {
        var e=register(EMAIL);clearInvocations(gateway);
        var route=path(organization,program)+"/"+id(e)+"/welcome";
        mvc.perform(get(route)).andExpect(status().isUnauthorized());
        mvc.perform(post(route).contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isUnauthorized());
        mvc.perform(get(route.replace(program.toString(),foreignProgram.toString())).header("Authorization",consultant)).andExpect(status().isNotFound());
        actorRole("LEADER");
        mvc.perform(get(route).header("Authorization",consultant)).andExpect(status().isForbidden());
        mvc.perform(post(route).header("Authorization",consultant).contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isForbidden());
        actorRole("CONSULTANT");
        change(e,0,"REVOKE").andExpect(status().isOk());
        mvc.perform(get(route).header("Authorization",consultant)).andExpect(status().isOk()).andExpect(jsonPath("$.available").value(false));
        mvc.perform(post(route).header("Authorization",consultant).contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isConflict());
        verifyNoInteractions(gateway);
    }

    @Test void concurrentWelcomeAcrossProgramsCannotGenerateTwoTemporaryPasswords() throws Exception {
        when(gateway.welcomeAvailable(any())).thenReturn(true);
        var first=register(EMAIL);var secondProgram=uuid7(0xa80);insertProgram(secondProgram,organization);
        var second=json.readTree(create(organization,secondProgram,valid(EMAIL)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        var entered=new java.util.concurrent.CountDownLatch(1);var release=new java.util.concurrent.CountDownLatch(1);
        when(gateway.resendWelcome(any())).thenAnswer(call->{entered.countDown();release.await(15,java.util.concurrent.TimeUnit.SECONDS);return "cognito:only-one";});
        try(var executor=java.util.concurrent.Executors.newSingleThreadExecutor()){
            var sending=executor.submit(()->mvc.perform(post(path(organization,program)+"/"+id(first)+"/welcome").header("Authorization",consultant)
                .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isOk()));
            try{
                assertThat(entered.await(15,java.util.concurrent.TimeUnit.SECONDS)).isTrue();
                mvc.perform(post(path(organization,secondProgram)+"/"+id(second)+"/welcome").header("Authorization",consultant)
                    .contentType(MediaType.APPLICATION_JSON).content("{\"confirmed\":true}")).andExpect(status().isConflict());
            }finally{release.countDown();}
            sending.get(15,java.util.concurrent.TimeUnit.SECONDS);
        }
        verify(gateway).resendWelcome(any());
    }

    private JsonNode enroll(String email) throws Exception {
        var registered = register(email);
        return json.readTree(retry(registered, organization, program).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
    }
    private ResultActions send(UUID org, UUID programId) throws Exception {
        return mvc.perform(post(path(org, programId) + "/invitation-delivery").header("Authorization", consultant));
    }
    private void existingParticipant(String userState, String memberState) {
        insertUser(existingUser);
        jdbcTemplate.update("update rti.users set cognito_subject=?, email=?, email_normalized=?, first_name='Existing', last_name='Profile', status=? where id=?",
                SUBJECT, EMAIL, EMAIL, userState, existingUser);
        insertMembership(existingMembership, organization, existingUser);
        jdbcTemplate.update("update rti.organization_memberships set status=? where id=?", memberState, existingMembership);
    }
    private void actorRole(String role) {
        jdbcTemplate.update("delete from rti.membership_roles where membership_id=?", actorMembership);
        jdbcTemplate.update("insert into rti.membership_roles values (?, ?)", actorMembership, role);
    }
    private void assertPending(JsonNode enrollment) {
        assertState("users", user(enrollment), "INVITED");
        assertState("organization_memberships", membership(enrollment), "PENDING");
        assertState("enrollments", id(enrollment), "INVITED");
        assertState("user_invitations", invitation(enrollment), "PENDING");
    }
    private void assertState(String table, UUID id, String state) {
        var database = "enrollments".equals(table) ? migratorJdbcTemplate() : jdbcTemplate;
        assertThat(database.queryForObject("select status from rti." + table + " where id=?", String.class, id)).isEqualTo(state);
    }
    private long count(String table) {
        var database = "enrollments".equals(table) ? migratorJdbcTemplate() : jdbcTemplate;
        return database.queryForObject("select count(*) from rti." + table + " where organization_id in (?, ?)", Long.class, organization, other);
    }
    private List<String> roles(UUID membership) {
        return jdbcTemplate.queryForList("select role from rti.membership_roles where membership_id=? order by role", String.class, membership);
    }
    private void expire(JsonNode enrollment) {
        jdbcTemplate.update("update rti.user_invitations set created_at=now()-interval '8 days', expires_at=now()-interval '1 second' where id=?",
                invitation(enrollment));
    }
    private UUID id(JsonNode enrollment) { return UUID.fromString(enrollment.path("id").asText()); }
    private UUID user(JsonNode enrollment) { return UUID.fromString(enrollment.path("participant").path("userId").asText()); }
    private UUID membership(JsonNode enrollment) { return UUID.fromString(enrollment.path("participant").path("membershipId").asText()); }
    private UUID invitation(JsonNode enrollment) { return UUID.fromString(enrollment.path("invitation").path("id").asText()); }
    private String path(UUID org, UUID programId) { return "/api/v1/organizations/" + org + "/programs/" + programId + "/enrollments"; }
    private ResultActions create(UUID org, UUID programId, String body) throws Exception {
        return mvc.perform(post(path(org, programId)).header("Authorization", consultant).contentType(MediaType.APPLICATION_JSON).content(body));
    }
    private ResultActions accept(JsonNode enrollment, String subject) throws Exception {
        return mvc.perform(post("/api/v1/invitations/" + invitation(enrollment) + "/accept").header("Authorization", token(subject)));
    }
    private ResultActions retry(JsonNode enrollment, UUID org, UUID programId) throws Exception {
        return mvc.perform(post(path(org, programId) + "/" + id(enrollment) + "/invitation-delivery").header("Authorization", consultant));
    }
    private String valid(String email) { return json.writeValueAsString(Map.of("email", email, "firstName", "Ana", "lastName", "Gómez")); }
    private String valid(String email, String role) {
        return json.writeValueAsString(Map.of("email", email, "firstName", "Ana", "lastName", "Gómez", "role", role));
    }
    private String token(String subject) {
        var now = Instant.now();
        var claims = JwtClaimsSet.builder().issuer(TEST_COGNITO_ISSUER).subject(subject).issuedAt(now).expiresAt(now.plusSeconds(300))
                .claim("token_use", "access").claim("client_id", TEST_COGNITO_CLIENT_ID)
                .claim("email", EMAIL).claim("cognito:groups", List.of("CONSULTANT", "SUPER_ADMIN"))
                .claim("custom:organizationId", other.toString()).build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();
    }
}

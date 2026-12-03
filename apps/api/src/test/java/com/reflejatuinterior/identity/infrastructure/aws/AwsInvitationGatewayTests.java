package com.reflejatuinterior.identity.infrastructure.aws;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.UUID;

import com.reflejatuinterior.identity.CollaboratorInvitations.Invitation;
import com.reflejatuinterior.identity.CollaboratorInvitations.InvitedRole;
import com.reflejatuinterior.identity.CollaboratorInvitations.DeliveryUnavailable;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import software.amazon.awssdk.services.cognitoidentityprovider.CognitoIdentityProviderClient;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminCreateUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserRequest;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AdminGetUserResponse;
import software.amazon.awssdk.services.cognitoidentityprovider.model.AttributeType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.DeliveryMediumType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.MessageActionType;
import software.amazon.awssdk.services.cognitoidentityprovider.model.UserStatusType;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.SendEmailRequest;
import software.amazon.awssdk.services.sesv2.model.SendEmailResponse;

class AwsInvitationGatewayTests {
    @Test
    void resendIncludesEmailRequiredByCognitoDeliveryMedium() {
        var cognito = mock(CognitoIdentityProviderClient.class);
        var ses = mock(SesV2Client.class);
        when(cognito.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .username("cognito-username").enabled(true).userStatus(UserStatusType.FORCE_CHANGE_PASSWORD)
                .userAttributes(attribute("sub", "cognito-subject"), attribute("email", "collaborator@example.test"))
                .build());
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class)))
                .thenReturn(AdminCreateUserResponse.builder().build());
        var gateway = new AwsInvitationGateway(cognito, ses,
                new InvitationAwsConfiguration.Settings("us-east-1", "us-east-1_pool",
                        "sender@example.test", "http://localhost:3000"), null);
        var invitation = new Invitation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), InvitedRole.COLLABORATOR,
                "cognito-subject", "cognito-username", "collaborator@example.test", "Collab", "Orator",
                "PENDING", Instant.parse("2026-09-20T00:00:00Z"), "FAILED");

        gateway.sendWelcomeIfRequired(invitation);

        var request = ArgumentCaptor.forClass(AdminCreateUserRequest.class);
        verify(cognito).adminCreateUser(request.capture());
        assertThat(request.getValue().username()).isEqualTo("collaborator@example.test");
        assertThat(request.getValue().messageAction()).isEqualTo(MessageActionType.RESEND);
        assertThat(request.getValue().desiredDeliveryMediums()).containsExactly(DeliveryMediumType.EMAIL);
        assertThat(request.getValue().userAttributes())
                .anySatisfy(value -> {
                    assertThat(value.name()).isEqualTo("email");
                    assertThat(value.value()).isEqualTo("collaborator@example.test");
                });
    }

    @Test
    void invitationUsesThePersonalizedWelcomeTemplateInTextAndHtml() {
        var cognito = mock(CognitoIdentityProviderClient.class);
        var ses = mock(SesV2Client.class);
        when(ses.sendEmail(any(SendEmailRequest.class)))
                .thenReturn(SendEmailResponse.builder().messageId("ses-message-id").build());
        var gateway = new AwsInvitationGateway(cognito, ses,
                new InvitationAwsConfiguration.Settings("us-east-1", "us-east-1_pool",
                        "sender@example.test", "http://localhost:3000/"), null);
        var invitation = new Invitation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                InvitedRole.COLLABORATOR, "secret-cognito-subject", "secret-cognito-username",
                "collaborator@example.test", "Collab &", "<Orator>", "PENDING",
                Instant.parse("2026-09-20T00:00:00Z"), "PENDING");

        assertThat(gateway.sendInvitation(invitation)).isEqualTo("ses-message-id");

        var request = ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(ses).sendEmail(request.capture());
        var message = request.getValue().content().simple();
        assertThat(message.subject().data()).isEqualTo("Tu espacio en Refleja Tu Interior ya está disponible");
        assertThat(request.getValue().fromEmailAddress()).isEqualTo("sender@example.test");
        assertThat(request.getValue().destination().toAddresses()).containsExactly("collaborator@example.test");
        assertThat(message.attachments()).isEmpty();
        assertThat(message.body().text().data())
                .contains("Hola, Collab & <Orator>:", "Te damos la bienvenida a Refleja Tu Interior.")
                .contains("Cuenta de Refleja\ncollaborator@example.test")
                .contains("[VER GUÍA DEL COLABORADOR]\n" + CollaboratorWelcomeEmail.GUIDE_URL)
                .contains("[INGRESAR A REFLEJA]\nhttp://localhost:3000/invitations")
                .contains("contraseña habitual", "marcayconexion@paularojas.com.co")
                .doesNotContain("secret-cognito-subject", "secret-cognito-username", "Clave temporal", "30 de octubre");
        assertThat(message.body().html().data())
                .contains("Hola, <strong>Collab &amp; &lt;Orator&gt;</strong>")
                .contains("collaborator@example.test", "contraseña habitual")
                .contains("href=\"" + CollaboratorWelcomeEmail.GUIDE_URL.replace("&", "&amp;") + "\" target=\"_blank\" rel=\"noopener noreferrer\"")
                .contains("href=\"http://localhost:3000/invitations\"")
                .contains(">Ingresar a Refleja</a>")
                .contains("href=\"mailto:marcayconexion@paularojas.com.co\"")
                .contains("https://reflejati.com/email/welcome-v1/laptop.png", "#082a55", "#c7f0fa")
                .doesNotContain("secret-cognito-subject", "secret-cognito-username", "Clave temporal", "{####}", "<Orator>", "30 de octubre");
    }

    @Test
    void welcomeKeepsTheAccessUrlBoundToTheConfiguredEnvironment() {
        for (String base : new String[]{"http://localhost:3000", "https://rti-dev.18-210-172-252.nip.io/", "https://plataforma.example.test"}) {
            var ses = mock(SesV2Client.class);
            when(ses.sendEmail(any(SendEmailRequest.class))).thenReturn(SendEmailResponse.builder().messageId("sent").build());
            var gateway = new AwsInvitationGateway(mock(CognitoIdentityProviderClient.class), ses,
                    new InvitationAwsConfiguration.Settings("us-east-1", "us-east-1_pool", "sender@example.test", base), null);
            gateway.sendInvitation(invitation(InvitedRole.COLLABORATOR));
            var request = ArgumentCaptor.forClass(SendEmailRequest.class);
            verify(ses).sendEmail(request.capture());
            String target = base.replaceAll("/+$", "") + "/invitations";
            assertThat(request.getValue().content().simple().body().text().data()).contains("[INGRESAR A REFLEJA]\n" + target);
            assertThat(request.getValue().content().simple().body().html().data()).contains("href=\"" + target + "\"");
        }
    }

    @Test
    void leaderAndHrKeepTheirRolesAndUseTheGenericWelcomeWithoutPassword() {
        for (var role : new InvitedRole[]{InvitedRole.LEADER, InvitedRole.COMPANY_ADMIN}) {
            var ses = mock(SesV2Client.class);
            when(ses.sendEmail(any(SendEmailRequest.class))).thenReturn(SendEmailResponse.builder().messageId("sent").build());
            var gateway = new AwsInvitationGateway(mock(CognitoIdentityProviderClient.class), ses,
                    new InvitationAwsConfiguration.Settings("us-east-1", "us-east-1_pool", "sender@example.test", "https://app.example.test"), null);
            gateway.sendInvitation(invitation(role));
            var request = ArgumentCaptor.forClass(SendEmailRequest.class);
            verify(ses).sendEmail(request.capture());
            var message = request.getValue().content().simple();
            assertThat(message.subject().data()).isEqualTo("Invitación a Refleja Tu Interior");
            assertThat(message.body().html().data()).contains("/refleja.png", "contraseña habitual").doesNotContain("Clave temporal", "UFINET");
            assertThat(message.body().text().data()).contains(role == InvitedRole.LEADER ? "Líder" : "RRHH")
                    .contains("https://app.example.test/invitations", CollaboratorWelcomeEmail.GUIDE_URL)
                    .doesNotContain("Clave temporal", "Coach Ejecutivo", "30 de octubre");
        }
    }

    @Test
    void welcomeEscapesRecipientFieldsWithoutReinterpretingTemplateTokens() {
        var html = CollaboratorWelcomeEmail.html("Ana <script>alert('x')</script> & \"Equipo\" ${invitation_url}",
                "ana+<test>&@example.test", "https://app.example.test/invitations?a=1&b=2");
        assertThat(html).contains("Ana &lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt; &amp; &quot;Equipo&quot; ${invitation_url}")
                .contains("ana+&lt;test&gt;&amp;@example.test")
                .contains("href=\"https://app.example.test/invitations?a=1&amp;b=2\"")
                .doesNotContain("<script>", "Clave temporal", "{####}");
    }

    @Test
    void missingProviderMessageIdIsNotReportedAsSuccessfulDelivery() {
        var ses = mock(SesV2Client.class);
        when(ses.sendEmail(any(SendEmailRequest.class))).thenReturn(SendEmailResponse.builder().build());
        var gateway = new AwsInvitationGateway(mock(CognitoIdentityProviderClient.class), ses,
                new InvitationAwsConfiguration.Settings("us-east-1", "us-east-1_pool", "sender@example.test", "https://app.example.test"), null);
        assertThatThrownBy(() -> gateway.sendInvitation(invitation(InvitedRole.COLLABORATOR))).isInstanceOf(DeliveryUnavailable.class);
    }

    @Test void welcomeAvailabilityAndResendUseCognitoStateForAllRolesAndNeverResetConfirmedAccounts() {
        for(var role:InvitedRole.values()) {
            var cognito=mock(CognitoIdentityProviderClient.class);var ses=mock(SesV2Client.class);
            var gateway=new AwsInvitationGateway(cognito,ses,new InvitationAwsConfiguration.Settings("us-east-1","us-east-1_pool","sender@example.test","https://app.example.test"),null);
            when(cognito.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .username("username-not-in-email").enabled(true).userStatus(UserStatusType.FORCE_CHANGE_PASSWORD)
                .userAttributes(attribute("sub","subject-not-in-email"),attribute("email","collaborator@example.test")).build());
            var metadata=mock(software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderResponseMetadata.class);
            when(metadata.requestId()).thenReturn("welcome-request");
            var reply=mock(AdminCreateUserResponse.class);when(reply.responseMetadata()).thenReturn(metadata);
            when(cognito.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(reply);
            assertThat(gateway.welcomeAvailable(invitation(role))).isTrue();
            gateway.resendWelcome(invitation(role));
            var request=ArgumentCaptor.forClass(AdminCreateUserRequest.class);verify(cognito).adminCreateUser(request.capture());
            assertThat(request.getValue().messageAction()).isEqualTo(MessageActionType.RESEND);
            assertThat(request.getValue().username()).isEqualTo("collaborator@example.test");
            org.mockito.Mockito.verifyNoInteractions(ses);
            org.mockito.Mockito.clearInvocations(cognito);
            when(cognito.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .username("username-not-in-email").enabled(true).userStatus(UserStatusType.CONFIRMED)
                .userAttributes(attribute("sub","subject-not-in-email"),attribute("email","collaborator@example.test")).build());
            assertThat(gateway.welcomeAvailable(invitation(role))).isFalse();
            assertThatThrownBy(()->gateway.resendWelcome(invitation(role))).isInstanceOf(com.reflejatuinterior.identity.CollaboratorInvitations.Conflict.class);
            org.mockito.Mockito.verify(cognito,org.mockito.Mockito.never()).adminCreateUser(any(AdminCreateUserRequest.class));
        }
    }

    @Test void sameAccountInTwoOrganizationsReceivesOnlyTheCorrespondingLogo() {
        var branding=mock(com.reflejatuinterior.organization.OrganizationBranding.class);
        var cognito=mock(CognitoIdentityProviderClient.class);
        var ses=mock(SesV2Client.class);
        when(ses.sendEmail(any(SendEmailRequest.class))).thenReturn(SendEmailResponse.builder().messageId("sent").build());
        var gateway=new AwsInvitationGateway(cognito, ses,
                new InvitationAwsConfiguration.Settings("us-east-1", "pool", "sender@example.test", "http://localhost:3000"), null, branding);
        var first=invitation(InvitedRole.COLLABORATOR);
        var second=invitation(InvitedRole.COLLABORATOR);
        when(branding.find(first.organizationId())).thenReturn(java.util.Optional.of(
                new com.reflejatuinterior.organization.OrganizationBranding.Logo("Empresa A & <Equipo>", "logos/a.png", "https://logos.example.test/a.png")));
        when(branding.find(second.organizationId())).thenReturn(java.util.Optional.of(
                new com.reflejatuinterior.organization.OrganizationBranding.Logo("Empresa B", "logos/b.png", "https://logos.example.test/b.png")));
        gateway.sendInvitation(first); gateway.sendInvitation(second);
        var messages=ArgumentCaptor.forClass(SendEmailRequest.class);
        verify(ses, org.mockito.Mockito.times(2)).sendEmail(messages.capture());
        assertThat(messages.getAllValues().get(0).content().simple().body().html().data())
                .contains("https://logos.example.test/a.png", "Empresa A &amp; &lt;Equipo&gt;")
                .doesNotContain("https://logos.example.test/b.png", "UFINET", "Movemos fibras", "Clave temporal", "src=\"http://localhost");
        assertThat(messages.getAllValues().get(1).content().simple().body().html().data())
                .contains("https://logos.example.test/b.png").doesNotContain("https://logos.example.test/a.png", "Clave temporal");
        org.mockito.Mockito.verifyNoInteractions(cognito);
    }

    @Test void cognitoResendCarriesOrganizationContextWithoutPasswordOrUserSuppliedLogoUrls() {
        var branding=mock(com.reflejatuinterior.organization.OrganizationBranding.class);
        var cognito=mock(CognitoIdentityProviderClient.class); var ses=mock(SesV2Client.class);
        var invitation=invitation(InvitedRole.COLLABORATOR);
        String key="logos/"+invitation.organizationId()+"/"+UUID.randomUUID()+".png";
        when(branding.find(invitation.organizationId())).thenReturn(java.util.Optional.of(
                new com.reflejatuinterior.organization.OrganizationBranding.Logo("Empresa", key, "https://logos.example.test/"+key)));
        when(cognito.adminGetUser(any(AdminGetUserRequest.class))).thenReturn(AdminGetUserResponse.builder()
                .username("internal").enabled(true).userStatus(UserStatusType.FORCE_CHANGE_PASSWORD)
                .userAttributes(attribute("sub", invitation.cognitoSubject()), attribute("email", invitation.email())).build());
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(AdminCreateUserResponse.builder().build());
        var gateway=new AwsInvitationGateway(cognito, ses,
                new InvitationAwsConfiguration.Settings("us-east-1", "pool", "sender@example.test", "https://reflejati.com"), null, branding);
        var reply=mock(AdminCreateUserResponse.class);
        var metadata=mock(software.amazon.awssdk.services.cognitoidentityprovider.model.CognitoIdentityProviderResponseMetadata.class);
        when(metadata.requestId()).thenReturn("welcome-request");
        when(reply.responseMetadata()).thenReturn(metadata);
        when(cognito.adminCreateUser(any(AdminCreateUserRequest.class))).thenReturn(reply);
        gateway.resendWelcome(invitation);
        var request=ArgumentCaptor.forClass(AdminCreateUserRequest.class); verify(cognito).adminCreateUser(request.capture());
        assertThat(request.getValue().clientMetadata()).containsEntry("organizationId", invitation.organizationId().toString())
                .containsEntry("organizationLogoKey", key).doesNotContainKeys("password", "temporaryPassword", "organizationLogoUrl");
        assertThat(request.getValue().temporaryPassword()).isNull();
        org.mockito.Mockito.verifyNoInteractions(ses);
    }

    private static Invitation invitation(InvitedRole role) {
        return new Invitation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), role,
                "subject-not-in-email", "username-not-in-email", "collaborator@example.test", "Ana", "Martínez", "PENDING",
                Instant.parse("2026-11-02T12:00:00Z"), "PENDING");
    }

    private static AttributeType attribute(String name, String value) {
        return AttributeType.builder().name(name).value(value).build();
    }
}

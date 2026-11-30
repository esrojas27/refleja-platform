package com.reflejatuinterior.identity.infrastructure.aws;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.UUID;
import com.reflejatuinterior.identity.ParticipantReminderMail;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.core.exception.SdkClientException;
import software.amazon.awssdk.services.sesv2.SesV2Client;
import software.amazon.awssdk.services.sesv2.model.*;

class AwsParticipantReminderMailTests {
    @Test void sendsOneUtf8EmailToOnlyTheParticipantWithEscapedCanonicalLinks() {
        var ses=mock(SesV2Client.class);when(ses.sendEmail(any(SendEmailRequest.class))).thenReturn(SendEmailResponse.builder().messageId("accepted").build());
        var gateway=new AwsParticipantReminderMail(ses,"sender@example.test","https://reflejati.com/");
        var id=UUID.randomUUID();var program=UUID.randomUUID();
        gateway.send(new ParticipantReminderMail.Message("juan@example.test","Juan <script>",program,"Coach & Ejecutivo",List.of(
            new ParticipantReminderMail.Item("ACTIVITY",id,"Reflexión <img>","Sesión 1","Corrección pendiente"),
            new ParticipantReminderMail.Item("SESSION_CLOSURE",id,"Encuesta de cierre","Sesión 2","Finaliza tu sesión"))));
        var captor=org.mockito.ArgumentCaptor.forClass(SendEmailRequest.class);verify(ses,times(1)).sendEmail(captor.capture());
        var sent=captor.getValue();assertThat(sent.destination().toAddresses()).containsExactly("juan@example.test");
        assertThat(sent.destination().bccAddresses()).isEmpty();assertThat(sent.destination().ccAddresses()).isEmpty();
        assertThat(sent.content().simple().body().html().data()).contains("Juan &lt;script&gt;","Coach &amp; Ejecutivo","#activity-"+id,"#session-closure-"+id)
            .doesNotContain("<script>","<img>","localhost");
        assertThat(sent.content().simple().body().text().data()).contains("https://reflejati.com/my-programs/"+program+"/activities");
    }
    @Test void distinguishesRejectionFromUncertainTransportResults() {
        var ses=mock(SesV2Client.class);var gateway=new AwsParticipantReminderMail(ses,"sender@example.test","https://reflejati.com");
        var message=new ParticipantReminderMail.Message("a@example.test","Ana",UUID.randomUUID(),"Coach",List.of());
        when(ses.sendEmail(any(SendEmailRequest.class))).thenThrow(MessageRejectedException.builder().statusCode(400).build());
        assertThatThrownBy(()->gateway.send(message)).isInstanceOf(ParticipantReminderMail.Unavailable.class);
        when(ses.sendEmail(any(SendEmailRequest.class))).thenThrow(SdkClientException.create("timeout"));
        assertThatThrownBy(()->gateway.send(message)).isInstanceOf(ParticipantReminderMail.Uncertain.class);
        when(ses.sendEmail(any(SendEmailRequest.class))).thenReturn(SendEmailResponse.builder().build());
        assertThatThrownBy(()->gateway.send(message)).isInstanceOf(ParticipantReminderMail.Uncertain.class);
    }
}

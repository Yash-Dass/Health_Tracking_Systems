package com.group15.health_tracking_system.user.service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.util.concurrent.Flow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import tools.jackson.databind.json.JsonMapper;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BrevoRegistrationSenderTests {
    private final HttpClient client = mock(HttpClient.class);
    private final BrevoRegistrationSender sender = new BrevoRegistrationSender("fixture", client);

    private SimpleMailMessage message() {
        var mail = new SimpleMailMessage();
        mail.setFrom("sender@example.test");
        mail.setTo("new@example.test");
        mail.setSubject("Verify your HealthTrack email");
        mail.setText("Check this \"sample\" code.\nExample only.");
        return mail;
    }

    @SuppressWarnings("unchecked")
    private void reply(int status) throws Exception {
        HttpResponse<Void> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(status);
        when(client.send(any(HttpRequest.class), ArgumentMatchers.<HttpResponse.BodyHandler<Void>>any()))
                .thenReturn(response);
    }

    @Test void sendsOnlyTheVerificationMessageOverHttps() throws Exception {
        reply(201);
        var mail = message();
        sender.send(mail);
        var captured = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client).send(captured.capture(), any());
        var request = captured.getValue();
        assertEquals("https://api.brevo.com/v3/smtp/email", request.uri().toString());
        assertEquals("POST", request.method());
        assertEquals("fixture", request.headers().firstValue("api-key").orElseThrow());
        assertEquals("application/json", request.headers().firstValue("Content-Type").orElseThrow());
        assertTrue(request.timeout().isPresent());

        var data = new ByteArrayOutputStream();
        request.bodyPublisher().orElseThrow().subscribe(new Flow.Subscriber<ByteBuffer>() {
            public void onSubscribe(Flow.Subscription subscription) { subscription.request(Long.MAX_VALUE); }
            public void onNext(ByteBuffer buffer) {
                byte[] bytes = new byte[buffer.remaining()];
                buffer.get(bytes);
                data.writeBytes(bytes);
            }
            public void onError(Throwable failure) { fail(failure); }
            public void onComplete() {}
        });
        var json = JsonMapper.builder().build().readTree(data.toByteArray());
        assertEquals(4, json.size());
        assertEquals(mail.getFrom(), json.at("/sender/email").asString());
        assertEquals(1, json.get("to").size());
        assertEquals(mail.getTo()[0], json.at("/to/0/email").asString());
        assertEquals(mail.getSubject(), json.get("subject").asString());
        assertEquals(mail.getText(), json.get("textContent").asString());
    }

    @ParameterizedTest @ValueSource(ints = {200, 302, 400, 401, 403, 429, 500, 503})
    void declinesUnexpectedResponses(int status) throws Exception {
        reply(status);
        assertThrows(MailSendException.class, () -> sender.send(message()));
        verify(client, times(1)).send(any(), any());
    }

    @Test void networkErrorsDoNotExposeSensitiveDetails() throws Exception {
        when(client.send(any(), any())).thenThrow(new IOException("private details"));
        var error = assertThrows(MailSendException.class, () -> sender.send(message()));
        assertFalse(error.toString().contains("private details"));
        assertFalse(error.toString().contains("fixture"));
        assertFalse(error.toString().contains("new@example.test"));
    }

    @Test void cancellationPreservesInterrupt() throws Exception {
        when(client.send(any(), any())).thenThrow(new InterruptedException());
        try {
            assertThrows(MailSendException.class, () -> sender.send(message()));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test void requiresOneRecipientAndAConfiguredKey() {
        assertThrows(IllegalStateException.class, () -> new BrevoRegistrationSender("", client));
        assertThrows(IllegalStateException.class, () -> new BrevoRegistrationSender("bad\nvalue", client));
        var mail = message();
        mail.setTo("one@example.test", "two@example.test");
        assertThrows(MailSendException.class, () -> sender.send(mail));
        verifyNoInteractions(client);
    }
}

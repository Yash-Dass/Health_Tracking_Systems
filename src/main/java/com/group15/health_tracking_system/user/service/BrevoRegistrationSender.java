package com.group15.health_tracking_system.user.service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.MailSendException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Hosted registration only. The local SMTP sender and its credentials stay separate. */
@Component
@Profile("render")
final class BrevoRegistrationSender implements MailSender {
    private static final URI ENDPOINT = URI.create("https://api.brevo.com/v3/smtp/email");
    private static final Logger LOG = LoggerFactory.getLogger(BrevoRegistrationSender.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final HttpClient client;
    private final String apiKey;

    @Autowired
    BrevoRegistrationSender(@Value("${BREVO_API_KEY:}") String key,
                            @Value("${app.registration.from:}") String from, RegistrationRules rules) {
        this(key, HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build());
        if (rules.validEmail(from) == null || !from.equals(from.strip())) {
            throw new IllegalStateException("Set MAIL_FROM to your verified Brevo sender.");
        }
    }

    BrevoRegistrationSender(String key, HttpClient client) {
        if (key == null || !key.matches("[!-~]+")) {
            throw new IllegalStateException("Set BREVO_API_KEY in the hosting environment.");
        }
        this.apiKey = key;
        this.client = client;
    }

    @Override
    public void send(SimpleMailMessage... messages) {
        for (SimpleMailMessage mail : messages) sendOne(mail);
    }

    private void sendOne(SimpleMailMessage mail) {
        if (mail.getTo() == null || mail.getTo().length != 1) {
            throw new MailSendException("Expected one recipient.");
        }
        // Only the address and verification message go to the email provider.
        var payload = Map.of(
                "sender", Map.of("name", "HealthTrack", "email", mail.getFrom()),
                "to", List.of(Map.of("email", mail.getTo()[0])),
                "subject", mail.getSubject(),
                "textContent", mail.getText());
        var request = HttpRequest.newBuilder(ENDPOINT)
                .timeout(Duration.ofSeconds(10))
                .header("api-key", apiKey)
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofByteArray(JSON.writeValueAsBytes(payload)))
                .build();
        try {
            // Do not log a recipient, response body, key or verification code.
            int status = client.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
            if (status == 201) return;
            LOG.warn("Brevo declined a verification message (HTTP {}).", status);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException unavailable) {
            LOG.warn("Could not reach the registration email provider.");
        }
        throw new MailSendException("Verification message was not accepted.");
    }
}

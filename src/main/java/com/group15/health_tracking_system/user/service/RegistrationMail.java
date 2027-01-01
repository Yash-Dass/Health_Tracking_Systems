package com.group15.health_tracking_system.user.service;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Service;

/** Verify the address before collecting a password or a private licence. */
@Service
public class RegistrationMail {
    private final MailSender sender;
    private final String from;
    private final SignupChallenge challenge;
    private final boolean local;
    private final RegistrationRules rules;
    private final Map<String, Window> limits = new HashMap<>();

    public RegistrationMail(ObjectProvider<JavaMailSender> senders, SignupChallenge challenge,
                            ObjectProvider<BrevoRegistrationSender> https,
                            RegistrationRules rules, @Value("${app.registration.from:}") String from,
                            @Value("${server.address:}") String bind,
                            @Value("${app.registration.local:false}") boolean allowLocal) {
        var hosted = https.getIfAvailable();
        this.sender = hosted == null ? senders.getIfAvailable() : hosted;
        this.from = from;
        this.challenge = challenge;
        this.rules = rules;
        this.local = allowLocal && "127.0.0.1".equals(bind) && sender == null && from.isBlank();
    }

    public boolean local() { return local; }
    public boolean ready() { return sender != null && rules.validEmail(from) != null; }
    public String pending() { return challenge.pending(Instant.now()); }
    public String verified() { return challenge.verified(Instant.now()); }
    public boolean confirm(String code) { return challenge.confirm(code, Instant.now()); }
    public void reset() { challenge.clear(); }

    public boolean matches(String email) {
        return local || (email != null && email.equals(verified()));
    }

    public void consume(String email) {
        if (!local && !challenge.consume(email, Instant.now())) throw new VerificationRequired();
    }

    public static final class VerificationRequired extends IllegalStateException {}

    public String request(String rawAddress, String remoteAddress) {
        String email = rules.validEmail(rawAddress);
        if (email == null) return "Enter an email address like name@example.com.";
        if (!ready()) return "Email verification is unavailable. Please try again later.";
        Instant now = Instant.now();
        if (!reserve(email, remoteAddress, now.getEpochSecond())) {
            return "Please wait at least a minute before requesting another code. Hourly limits also apply.";
        }
        try {
            challenge.issue(email, now, code -> {
                SimpleMailMessage mail = new SimpleMailMessage();
                mail.setFrom(from);
                mail.setTo(email);
                mail.setSubject("Verify your HealthTrack email");
                mail.setText("Your HealthTrack registration code is " + code
                        + ". It expires in 10 minutes. Enter it only in the browser where you requested it."
                        + " If you didn't request a code, ignore this message. Do not share it.");
                sender.send(mail);
            });
            return null;
        } catch (MailException failure) {
            return "We couldn't send the code. Check your address and try again later.";
        }
    }

    // Single-instance limits. Trust the socket peer, never a client-supplied forwarding header.
    private record Window(long start, long last, int sent) {
        Window next(long now) { return new Window(start, now, sent + 1); }
    }

    synchronized boolean reserve(String email, String ip, long now) {
        limits.values().removeIf(window -> now - window.start() >= 3600);
        if (limits.size() >= 10_000) return false;
        Window addr = limits.getOrDefault("mail:" + email, new Window(now, now - 60, 0));
        Window peer = limits.getOrDefault("ip:" + ip, new Window(now, now - 60, 0));
        if (addr.sent() >= 5 || peer.sent() >= 20 || now - addr.last() < 60) return false;
        limits.put("mail:" + email, addr.next(now));
        limits.put("ip:" + ip, peer.next(now));
        return true;
    }
}

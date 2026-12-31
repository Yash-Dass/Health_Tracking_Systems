package com.group15.health_tracking_system.user.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.function.Consumer;

import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.SessionScope;

/** Only a proof of email control lives in this browser session. No signup details are stored. */
@Component
@SessionScope
public class SignupChallenge {
    private static final SecureRandom RANDOM = new SecureRandom();
    private String address;
    private Instant expiry;
    private byte[] codeDigest;
    private int tries;

    public synchronized void issue(String email, Instant now, Consumer<String> send) {
        clear();
        String code = String.format(Locale.ROOT, "%08d", RANDOM.nextInt(100_000_000));
        send.accept(code);
        codeDigest = digest(code);
        address = email;
        expiry = now.plus(Duration.ofMinutes(10));
        tries = 5;
    }

    public synchronized boolean confirm(String code, Instant now) {
        if (pending(now) == null) return false;
        if (code != null && code.matches("[0-9]{8}") && MessageDigest.isEqual(digest(code), codeDigest)) {
            codeDigest = null;
            expiry = now.plus(Duration.ofMinutes(15));
            return true;
        }
        if (--tries == 0) clear();
        return false;
    }

    public synchronized String pending(Instant now) {
        return live(now) && codeDigest != null ? address : null;
    }

    public synchronized String verified(Instant now) {
        return live(now) && codeDigest == null ? address : null;
    }

    public synchronized boolean consume(String email, Instant now) {
        if (email == null || !email.equals(verified(now))) return false;
        clear();
        return true;
    }

    public synchronized void clear() {
        address = null;
        expiry = null;
        codeDigest = null;
        tries = 0;
    }

    private boolean live(Instant now) {
        if (expiry != null && !now.isBefore(expiry)) clear();
        return address != null;
    }

    private static byte[] digest(String code) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("SHA-256 unavailable", unavailable);
        }
    }
}

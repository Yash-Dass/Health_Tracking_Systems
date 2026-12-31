package com.group15.health_tracking_system.medication.plan;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.*;
import java.util.*;
import java.util.stream.Collectors;

/** Only explicitly named parameters are consumed. Entity binding is deliberately avoided. */
record PlanInput(Map<String, String> values) {
    static final Set<String> DRAFT = Set.of("medicine", "dose", "route", "zone", "from", "end",
            "kind", "times", "minutes", "unit", "trigger", "match", "instructions", "previous");

    static void require(boolean ok, String message) {
        if (!ok) throw new Invalid(message);
    }

    static class Invalid extends RuntimeException {
        Invalid(String message) { super(message); }
    }

    static final class StartExpired extends Invalid {
        StartExpired() {
            super("The selected start has passed. Clear the start to use the signing time, or choose a future time.");
        }
    }

    String text(String name, int max) {
        String value = values.getOrDefault(name, "").strip().replace("\r\n", "\n");
        require(value.length() <= max, "The " + name + " field exceeds " + max + " characters.");
        return value;
    }

    String need(String name, int max) {
        String value = text(name, max);
        require(!value.isBlank(), "Please provide " + name + ".");
        return value;
    }

    long number(String name) {
        try { return Long.parseLong(need(name, 20)); }
        catch (NumberFormatException ex) { throw new Invalid("Invalid " + name + "."); }
    }

    Long optional(String name) {
        return text(name, 20).isEmpty() ? null : number(name);
    }

    String token() {
        String key = need("token", 36);
        require(key.matches("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}"), "Reload the form.");
        return key;
    }

    String fingerprint(String scope) {
        try {
            var md = MessageDigest.getInstance("SHA-256");
            md.update(scope.getBytes(StandardCharsets.UTF_8));
            new TreeMap<>(values).forEach((k, v) -> {
                if (!k.startsWith("_") && !k.equals("token")) {
                    String part = k.length() + "/" + k + v.length() + "/" + v;
                    md.update(part.getBytes(StandardCharsets.UTF_8));
                }
            });
            return HexFormat.of().formatHex(md.digest());
        } catch (NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    Map<String,String> draft() {
        return DRAFT.stream().collect(Collectors.toMap(k -> k, k -> text(k, 1000)));
    }

    ZoneId zone() {
        String id = need("zone", 64);
        require(ZoneId.getAvailableZoneIds().contains(id), "Choose a named zone such as Pacific/Fiji.");
        return ZoneId.of(id);
    }

    Instant time(String field, ZoneId zone) {
        String s = text(field, 32);
        if (s.isEmpty()) return null;
        try {
            var local = LocalDateTime.parse(s);
            require(local.getYear() >= 1900 && local.getYear() <= 9998 && local.getNano() == 0,
                    "Use a valid date with whole seconds.");
            var offsets = zone.getRules().getValidOffsets(local);
            require(offsets.size() == 1, "That local time is ambiguous or missing. Check the time zone.");
            return local.toInstant(offsets.getFirst());
        } catch (DateTimeException ex) { throw new Invalid("Invalid " + field + " date or time."); }
    }

    Instant past(String field, ZoneId zone, Instant now) {
        var value = time(field, zone);
        require(value == null || !value.isAfter(now), "An actual time cannot be in the future.");
        return value;
    }
}

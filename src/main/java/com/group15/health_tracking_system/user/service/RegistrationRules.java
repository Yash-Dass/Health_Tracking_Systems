package com.group15.health_tracking_system.user.service;

import com.group15.health_tracking_system.user.dto.RegistrationRequest;
import com.group15.health_tracking_system.user.entity.Role;
import jakarta.validation.Validator;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Same rules for MVC submissions and non-HTTP callers of UserService. */
@Component
public class RegistrationRules {
    private final Validator validator;

    public RegistrationRules(Validator validator) {
        this.validator = validator;
    }

    public String validEmail(String input) {
        var request = new RegistrationRequest();
        request.setEmail(input);
        return validator.validateProperty(request, "email").isEmpty() ? request.getEmail() : null;
    }

    public void validate(RegistrationRequest request) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (var violation : validator.validate(request)) {
            errors.putIfAbsent(violation.getPropertyPath().toString(), violation.getMessage());
        }
        if (request.getRole() != Role.PATIENT && request.getRole() != Role.PROVIDER) {
            errors.put("role", "Select Patient or Healthcare Provider.");
        }
        String password = request.getPassword();
        if (password != null && !password.isBlank()) {
            String error = passwordError(password, request.getEmail());
            if (error != null) errors.put("password", error);
            if (!password.equals(request.getConfirmPassword())) {
                errors.put("confirmPassword", "The passwords do not match.");
            }
        }
        if (!errors.isEmpty()) throw new Invalid(errors);
    }

    private static final Set<String> COMMON = Set.of(
            "password1234567", "password12345678", "password123456789", "passwordpassword",
            "iloveyouiloveyou", "qwertyuiopasdfgh", "qwertyuiop12345", "123456789012345",
            "1234567890123456", "12345678901234567890", "letmeinletmeinletmein",
            "healthtrack12345", "healthtrack123!", "healthtrack2027", "changemechangeme");

    // BCrypt accepts at most 72 bytes. Count Unicode code points for the minimum.
    static String passwordError(String password, String email) {
        if (password == null || password.isBlank() || password.codePointCount(0, password.length()) < 15) {
            return "Use at least 15 characters. A phrase with several words works well.";
        }
        if (password.length() > 72 || password.getBytes(StandardCharsets.UTF_8).length > 72) {
            return "Use at most 72 UTF-8 bytes. Some characters use more than one byte.";
        }
        if (password.codePoints().anyMatch(Character::isISOControl)) {
            return "Remove control characters from your password.";
        }
        String folded = password.strip().toLowerCase(Locale.ROOT);
        if (COMMON.contains(folded) || folded.equalsIgnoreCase(email)
                || folded.matches("(?s)(.{1,8})\\1+")) {
            return "Choose a less predictable password that differs from your email.";
        }
        return null;
    }

    public static final class Invalid extends IllegalArgumentException {
        private final Map<String,String> fields;

        public Invalid(Map<String,String> fields) {
            super("Check the registration details.");
            this.fields = Map.copyOf(fields);
        }

        public Map<String, String> fields() { return fields; }
    }
}

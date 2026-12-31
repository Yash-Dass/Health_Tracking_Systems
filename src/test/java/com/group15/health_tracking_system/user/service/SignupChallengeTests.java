package com.group15.health_tracking_system.user.service;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SignupChallengeTests {
    private final SignupChallenge challenge = new SignupChallenge();
    private final Instant start = Instant.parse("2027-01-01T00:00:00Z");
    private final AtomicReference<String> code = new AtomicReference<>();
    private static final String EMAIL = "person@example.test";

    @Test void codeAndProofAreEachSingleUseAndMailboxBound() {
        challenge.issue(EMAIL, start, code::set);
        assertNull(challenge.verified(start));
        assertTrue(challenge.confirm(code.get(), start.plusSeconds(599)));
        assertFalse(challenge.confirm(code.get(), start.plusSeconds(600)));
        assertFalse(challenge.consume("other@example.test", start.plusSeconds(601)));
        assertTrue(challenge.consume(EMAIL, start.plusSeconds(602)));
        assertFalse(challenge.consume(EMAIL, start.plusSeconds(603)));
    }

    @Test void codeAndProofHaveIndependentTimeouts() {
        challenge.issue(EMAIL, start, code::set);
        assertFalse(challenge.confirm(code.get(), start.plusSeconds(600)));
        challenge.issue(EMAIL, start, code::set);
        assertTrue(challenge.confirm(code.get(), start));
        assertFalse(challenge.consume(EMAIL, start.plusSeconds(900)));
    }

    @Test void invalidAttemptsAreLimitedAndResetClearsPendingChallenge() {
        challenge.issue(EMAIL, start, code::set);
        for (int i=0; i<5; i++) assertFalse(challenge.confirm("incorrect", start));
        assertFalse(challenge.confirm(code.get(), start));
        challenge.issue(EMAIL, start, code::set);
        challenge.clear();
        assertFalse(challenge.confirm(code.get(), start));
    }

    @Test void mailErrorDoesNotLeaveAUsableChallenge() {
        challenge.issue(EMAIL, start, code::set);
        assertThrows(IllegalStateException.class, () ->
                challenge.issue(EMAIL, start, value -> { throw new IllegalStateException(); }));
        assertNull(challenge.pending(start));
        assertFalse(challenge.confirm(code.get(), start));
    }

    @Test void passwordsHaveInclusiveUnicodeAndByteBoundaries() {
        assertNull(RegistrationRules.passwordError("a b c d e f g h", EMAIL));
        assertNull(RegistrationRules.passwordError("🐚"+"x".repeat(68), EMAIL));
        assertNotNull(RegistrationRules.passwordError("🐚"+"x".repeat(69), EMAIL));
        assertNotNull(RegistrationRules.passwordError("🐚"+"y".repeat(13), EMAIL));
    }
}

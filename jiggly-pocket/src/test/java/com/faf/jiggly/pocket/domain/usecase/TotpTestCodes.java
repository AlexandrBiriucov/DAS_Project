package com.faf.jiggly.pocket.domain.usecase;

import java.time.Instant;

/**
 * Test-only: plays the authenticator app. Computes the code an app would show right now for a Base32 secret.
 * Lives in the domain package (test sources) to reach TotpService's package-private code function.
 */
public final class TotpTestCodes {

    private TotpTestCodes() {
    }

    /** The code for the current 30-second step (the server accepts ±1 step, so a step change mid-test is fine). */
    public static String currentCode(String base32Secret) {
        return codeAtStep(base32Secret, currentStep());
    }

    /**
     * The code for the NEXT 30-second step (the server accepts it: ±1 step of drift). Used for a second code
     * right after confirm, so it is always a newer step than the one confirm stored (replay protection).
     */
    public static String nextCode(String base32Secret) {
        return codeAtStep(base32Secret, currentStep() + 1);
    }

    /** The code an app would show at the given moment (for tests that move the server clock). */
    public static String codeAt(String base32Secret, Instant moment) {
        return codeAtStep(base32Secret, Math.floorDiv(moment.getEpochSecond(), TotpService.STEP_SECONDS));
    }

    /** A well-formed 6-digit code that is wrong for the previous, current and next step. */
    public static String wrongCode(String base32Secret) {
        var step = currentStep();
        var valid = java.util.Set.of(codeAtStep(base32Secret, step - 1), codeAtStep(base32Secret, step),
                codeAtStep(base32Secret, step + 1));
        for (int candidate = 0; ; candidate++) {
            var code = String.format("%06d", candidate);
            if (!valid.contains(code)) {
                return code;
            }
        }
    }

    private static String codeAtStep(String base32Secret, long step) {
        return TotpService.codeAt(Base32.decode(base32Secret), step);
    }

    private static long currentStep() {
        return Math.floorDiv(Instant.now().getEpochSecond(), TotpService.STEP_SECONDS);
    }
}

package com.faf.jiggly.pocket.domain.model;

import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * A user's TOTP two-factor state. Secrets are held here only in encrypted form (AES-256-GCM, Base64),
 * never as the Base32 value an authenticator app sees.
 *
 * @param encryptedSecret        the active secret; present when 2FA is on
 * @param enabled                2FA is on: login needs a code
 * @param encryptedPendingSecret a secret from "setup" that is not confirmed yet
 * @param lastAcceptedStep       the last 30-second time step whose code was accepted (replay protection)
 */
public record TwoFactor(Optional<String> encryptedSecret,
                        boolean enabled,
                        Optional<String> encryptedPendingSecret,
                        OptionalLong lastAcceptedStep) {

    private static final TwoFactor OFF = new TwoFactor(Optional.empty(), false, Optional.empty(), OptionalLong.empty());

    public TwoFactor {
        Objects.requireNonNull(encryptedSecret, "encryptedSecret is null");
        Objects.requireNonNull(encryptedPendingSecret, "encryptedPendingSecret is null");
        Objects.requireNonNull(lastAcceptedStep, "lastAcceptedStep is null");
        if (enabled && encryptedSecret.isEmpty()) {
            throw new IllegalArgumentException("2FA can't be enabled without a secret");
        }
    }

    /** 2FA never set up: the state of every existing user. */
    public static TwoFactor off() {
        return OFF;
    }
}

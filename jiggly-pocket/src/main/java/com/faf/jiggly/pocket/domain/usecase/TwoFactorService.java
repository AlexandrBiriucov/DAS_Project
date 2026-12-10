package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.TwoFactor;
import com.faf.jiggly.pocket.domain.model.User;
import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * Turning TOTP two-factor authentication on, in two steps:
 * <ol>
 *   <li>{@link #setup}: a new random secret is stored encrypted as "pending" and returned once, so the user can
 *       add it to an authenticator app. 2FA is not on yet.</li>
 *   <li>{@link #confirm}: the user types a code from the app. Only if it matches does the pending secret become
 *       the active one. This proves the app really has the secret, so nobody locks themselves out with a typo.</li>
 * </ol>
 * Secrets are encrypted with {@link EncryptionService} (AES-256-GCM) before they reach the repository, and are
 * never logged. Logs contain user ids only.
 */
@Service
public class TwoFactorService {

    private static final Logger LOG = LoggerFactory.getLogger(TwoFactorService.class);

    private final UserRepository userRepository;
    private final TotpService totpService;
    private final EncryptionService encryptionService;

    public TwoFactorService(UserRepository userRepository, TotpService totpService, EncryptionService encryptionService) {
        this.userRepository = userRepository;
        this.totpService = totpService;
        this.encryptionService = encryptionService;
    }

    /** What setup returns: the only time the plain (Base32) secret leaves the server. */
    public record Setup(String otpauthUrl, String secret) {}

    /** Starts (or restarts) setup. A new call replaces the pending secret, so an older QR code stops working. */
    public Setup setup(UserId userId) {
        var user = load(userId);
        if (user.twoFactor().enabled()) {
            throw new AlreadyEnabledException();
        }
        var secret = totpService.generateSecret();
        var pending = new TwoFactor(Optional.empty(), false, Optional.of(encrypt(secret)),
                user.twoFactor().lastAcceptedStep());
        userRepository.updateTwoFactor(userId, pending);
        LOG.info("2FA setup started for user {}", userId.asString());
        return new Setup(totpService.otpauthUrl(user.email(), secret), secret);
    }

    /** Turns 2FA on if the code matches the pending secret. The matched time step is stored (replay protection). */
    public void confirm(UserId userId, String code) {
        var user = load(userId);
        var encryptedPending = user.twoFactor().encryptedPendingSecret()
                .orElseThrow(() -> new InvalidCodeException("No 2FA setup in progress"));
        var step = totpService.verify(decrypt(encryptedPending), code);
        if (step.isEmpty()) {
            throw new InvalidCodeException("Invalid code");
        }
        userRepository.updateTwoFactor(userId,
                new TwoFactor(Optional.of(encryptedPending), true, Optional.empty(), OptionalLong.of(step.getAsLong())));
        LOG.info("2FA enabled for user {}", userId.asString());
    }

    /**
     * The code step of a 2FA login: true if the code matches the user's active secret. The matched time step
     * is stored (replay protection: from 2FA.4 an older or equal step is refused). A user whose 2FA is off
     * (e.g. disabled meanwhile) never passes here.
     */
    public boolean verifyLogin(UserId userId, String code) {
        var user = load(userId);
        var twoFactor = user.twoFactor();
        if (!twoFactor.enabled()) {
            return false;
        }
        var step = totpService.verify(decrypt(twoFactor.encryptedSecret().orElseThrow()), code);
        if (step.isEmpty()) {
            LOG.info("2FA login: wrong code for user {}", userId.asString());
            return false;
        }
        userRepository.updateTwoFactor(userId, new TwoFactor(twoFactor.encryptedSecret(), true,
                twoFactor.encryptedPendingSecret(), OptionalLong.of(step.getAsLong())));
        LOG.info("2FA login: code accepted for user {}", userId.asString());
        return true;
    }

    public boolean isEnabled(UserId userId) {
        return load(userId).twoFactor().enabled();
    }

    private User load(UserId userId) {
        return userRepository.findById(userId).orElseThrow(() -> new IllegalStateException("User not found"));
    }

    /** Base32 secret -> AES-256-GCM (random IV) -> Base64 text for the varchar column. */
    private String encrypt(String base32Secret) {
        return Base64.getEncoder().encodeToString(encryptionService.encrypt(base32Secret.getBytes(StandardCharsets.US_ASCII)));
    }

    private String decrypt(String stored) {
        return new String(encryptionService.decrypt(Base64.getDecoder().decode(stored)), StandardCharsets.US_ASCII);
    }

    /** 2FA is already on: setup would replace a working secret. Mapped to 409. */
    public static class AlreadyEnabledException extends RuntimeException {
        public AlreadyEnabledException() {
            super("2FA is already enabled");
        }
    }

    /** Wrong code, or nothing to confirm. Fixed messages only, never the code or the secret. Mapped to 400. */
    public static class InvalidCodeException extends RuntimeException {
        public InvalidCodeException(String message) {
            super(message);
        }
    }
}

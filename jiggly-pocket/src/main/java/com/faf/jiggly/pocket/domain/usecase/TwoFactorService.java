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
    private final UserService userService;
    private final TotpService totpService;
    private final EncryptionService encryptionService;

    public TwoFactorService(UserRepository userRepository, UserService userService,
                            TotpService totpService, EncryptionService encryptionService) {
        this.userRepository = userRepository;
        this.userService = userService;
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
        // the confirm code counts as used: a login right after it needs the next code. Never lower the stored step.
        var previous = user.twoFactor().lastAcceptedStep();
        var lastStep = Math.max(step.getAsLong(), previous.isPresent() ? previous.getAsLong() : Long.MIN_VALUE);
        userRepository.updateTwoFactor(userId,
                new TwoFactor(Optional.of(encryptedPending), true, Optional.empty(), OptionalLong.of(lastStep)));
        LOG.info("2FA enabled for user {}", userId.asString());
    }

    /**
     * The code step of a 2FA login: true if the code matches the user's active secret AND was not used before.
     * A user whose 2FA is off (e.g. disabled meanwhile) never passes here.
     */
    public boolean verifyLogin(UserId userId, String code) {
        var user = load(userId);
        if (!user.twoFactor().enabled()) {
            return false;
        }
        var accepted = checkCodeOnce(user, code);
        LOG.info("2FA login: code {} for user {}", accepted ? "accepted" : "rejected", userId.asString());
        return accepted;
    }

    /**
     * Turns 2FA off. Needs the password AND a current code (a stolen session alone is not enough).
     * Both are checked before anything changes; one message for either mistake, so an attacker with the
     * session doesn't learn which one was wrong.
     */
    public void disable(UserId userId, String rawPassword, String code) {
        var user = load(userId);
        if (!user.twoFactor().enabled()) {
            throw new NotEnabledException();
        }
        if (!passwordAndCodeMatch(user, rawPassword, code)) {
            LOG.info("2FA disable refused for user {}", userId.asString());
            throw new WrongPasswordOrCodeException();
        }
        userRepository.updateTwoFactor(userId, new TwoFactor(Optional.empty(), false, Optional.empty(),
                currentLastStep(userId)));
        LOG.info("2FA disabled for user {}", userId.asString());
    }

    public boolean isEnabled(UserId userId) {
        return load(userId).twoFactor().enabled();
    }

    /**
     * For important changes by a logged-in user with 2FA: the password AND a code that wasn't used before. Doesn't say
     * which one was wrong. False if 2FA is off (turned off meanwhile).
     */
    public boolean passwordAndCodeMatch(UserId userId, String rawPassword, String code) {
        var user = load(userId);
        return user.twoFactor().enabled() && passwordAndCodeMatch(user, rawPassword, code);
    }

    /** The code is only "spent" (replay protection) when the password was right too. */
    private boolean passwordAndCodeMatch(User user, String rawPassword, String code) {
        return userService.passwordMatches(user, rawPassword) && checkCodeOnce(user, code);
    }

    /**
     * Code matches the active secret (±1 step) and its time step is newer than the last accepted one.
     * The step is stored atomically, so the same code can never be used twice, not even by two parallel requests.
     */
    private boolean checkCodeOnce(User user, String code) {
        var step = totpService.verify(decrypt(user.twoFactor().encryptedSecret().orElseThrow()), code);
        return step.isPresent() && userRepository.acceptTimeStepIfNewer(user.id(), step.getAsLong());
    }

    /** Re-read: checkCodeOnce may just have stored a newer step. Kept after disable (harmless, never decreases). */
    private OptionalLong currentLastStep(UserId userId) {
        return load(userId).twoFactor().lastAcceptedStep();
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

    /** Disable while 2FA is off. Mapped to 409. */
    public static class NotEnabledException extends RuntimeException {
        public NotEnabledException() {
            super("2FA is not enabled");
        }
    }

    /** Disable with a wrong password or code (or a code used before). One message for all. Mapped to 401. */
    public static class WrongPasswordOrCodeException extends RuntimeException {
        public WrongPasswordOrCodeException() {
            super("Invalid password or code");
        }
    }

    /** Wrong code, or nothing to confirm. Fixed messages only, never the code or the secret. Mapped to 400. */
    public static class InvalidCodeException extends RuntimeException {
        public InvalidCodeException(String message) {
            super(message);
        }
    }
}

package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.model.UserId;
import com.faf.jiggly.pocket.domain.port.LoginAttemptRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;

/**
 * Slows down guessing of passwords (at login and wherever a logged-in user types their password again) and of 2FA codes.
 *
 * <p>Passwords: three counters, because each alone has a gap:
 * <ul>
 *   <li>email + sender: 5 attempts, then 1, 2, 4, 8, 15, 15, ... minutes of waiting. Not the account is blocked but
 *       this sender, otherwise anybody could lock somebody else out by typing wrong passwords;</li>
 *   <li>sender: 100 attempts, then one per minute. Against trying one common password on many accounts;</li>
 *   <li>email: 200 attempts, then one per minute. Against guessing from many computers. One sender alone gets less
 *       than 200 attempts a day (first counter), so a single person can't trigger it.</li>
 * </ul>
 * 2FA codes: 5 per password step are limited by PendingLoginService, but whoever knows the password can start again and
 * again. So wrong codes are also counted over all rounds: 10 per user + sender, 120 per user, then waiting as above.
 * Every place that checks a code needs {@link #tryCode}, also if it checks the password too: a normal login resets the
 * password counters, so they alone would allow endless guessing of codes.
 *
 * <p>Everything is forgotten a day after the last attempt. Unknown emails are counted like real ones, so the answers
 * don't tell which accounts exist.
 */
@Service
public class LoginThrottle {

    private static final Duration MEMORY = Duration.ofDays(1);

    private record Counter(String key, int free, int maxBlockMinutes) {
    }

    private final LoginAttemptRepository repository;
    private final KeyedHash hash;
    private final Clock clock;

    public LoginThrottle(LoginAttemptRepository repository, KeyedHash hash, Clock clock) {
        this.repository = repository;
        this.hash = hash;
        this.clock = clock;
    }

    /**
     * Must be called BEFORE the password is checked, and the password only checked if the result is empty (counting
     * afterwards would let parallel requests through). Otherwise the result is the time to wait.
     */
    public Optional<Duration> tryAttempt(String email, String ip) {
        return countAll(pair(email, ip), sender(ip), account(email));
    }

    /** Like {@link #tryAttempt}, for 2FA codes: call it before the code is checked. */
    public Optional<Duration> tryCode(UserId user, String ip) {
        return countAll(codesFromSender(user, ip), codes(user));
    }

    public void codeWasCorrect(UserId user, String ip) {
        repository.reset(codesFromSender(user, ip).key());
        repository.reset(codes(user).key());
    }

    /** The narrowest counter must come first: attempts it refuses must not fill the others. */
    private Optional<Duration> countAll(Counter... counters) {
        var now = clock.instant();
        repository.deleteOlderThan(now.minus(MEMORY));
        for (var counter : counters) {
            if (!repository.count(counter.key(), counter.free(), counter.maxBlockMinutes(), now)) {
                return Optional.of(repository.blockedUntil(counter.key())
                        .map(until -> Duration.between(now, until)).filter(Duration::isPositive)
                        .orElse(Duration.ofSeconds(1)));   // the block ended or was removed just now
            }
        }
        return Optional.empty();
    }

    /** The password was right. The sender's counter isn't reset, or an attacker could reset it with an own account. */
    public void passwordWasCorrect(String email, String ip) {
        repository.reset(pair(email, ip).key());
        repository.reset(account(email).key());
        repository.uncount(sender(ip).key());
    }

    private Counter pair(String email, String ip) {
        return new Counter(hash.of("pair|" + network(ip) + "|" + UserService.normalize(email)), 5, 15);
    }

    private Counter sender(String ip) {
        return new Counter(hash.of("sender|" + network(ip)), 100, 1);
    }

    private Counter account(String email) {
        return new Counter(hash.of("account|" + UserService.normalize(email)), 200, 1);
    }

    private Counter codesFromSender(UserId user, String ip) {
        return new Counter(hash.of("codes|" + network(ip) + "|" + user.asString()), 10, 15);
    }

    /** One sender alone gets fewer than 120 codes a day, so it can't make the user wait on other devices. */
    private Counter codes(UserId user) {
        return new Counter(hash.of("codes|" + user.asString()), 120, 15);
    }

    /** With IPv6 one connection gets billions of addresses; they have the first four groups in common (/64). */
    static String network(String ip) {
        if (!ip.contains(":")) {
            return ip;
        }
        try {
            var bytes = java.net.InetAddress.ofLiteral(ip).getAddress();
            return bytes.length == 4 ? ip : java.util.HexFormat.of().formatHex(bytes, 0, 8);
        } catch (IllegalArgumentException e) {
            return ip;
        }
    }
}

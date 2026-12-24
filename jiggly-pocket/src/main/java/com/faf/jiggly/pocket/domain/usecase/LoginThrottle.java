package com.faf.jiggly.pocket.domain.usecase;

import com.faf.jiggly.pocket.domain.port.LoginAttemptRepository;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

/**
 * Slows down password guessing. Three counters, because each alone has a gap:
 * <ul>
 *   <li>email + sender: 5 attempts, then 1, 2, 4, 8, 15, 15, ... minutes of waiting. Not the account is blocked but
 *       this sender, otherwise anybody could lock somebody else out by typing wrong passwords;</li>
 *   <li>sender: 100 attempts, then one per minute. Against trying one common password on many accounts;</li>
 *   <li>email: 200 attempts, then one per minute. Against guessing from many computers. One sender alone gets less
 *       than 200 attempts a day (first counter), so a single person can't trigger it.</li>
 * </ul>
 * Everything is forgotten a day after the last attempt. Unknown emails are counted like real ones, so the answers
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
        var now = clock.instant();
        repository.deleteOlderThan(now.minus(MEMORY));
        // the narrowest counter first: attempts it refuses must not fill the other two
        for (var counter : List.of(pair(email, ip), sender(ip), account(email))) {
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

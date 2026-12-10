package com.faf.jiggly.pocket.domain.usecase;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashSet;

import static org.assertj.core.api.Assertions.assertThat;

/** Plain unit tests (no Spring, no Docker): TOTP math with a fixed Clock. */
class TotpServiceTests {

    /** The RFC 6238 appendix B test secret for SHA-1: the ASCII bytes "12345678901234567890". */
    private static final byte[] RFC_KEY = "12345678901234567890".getBytes(StandardCharsets.US_ASCII);
    private static final String RFC_SECRET = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ";   // the same key in Base32

    private static TotpService at(long epochSeconds) {
        return new TotpService(Clock.fixed(Instant.ofEpochSecond(epochSeconds), ZoneOffset.UTC));
    }

    // ---------- RFC 6238 test vectors (SHA-1; the RFC lists 8 digits, a 6-digit code is the last 6 of them) ----------

    @ParameterizedTest(name = "time {0} -> {1}")
    @CsvSource({
            "59,          287082",   // RFC: 94287082
            "1111111109,  081804",   // RFC: 07081804
            "1111111111,  050471",   // RFC: 14050471
            "1234567890,  005924",   // RFC: 89005924
            "2000000000,  279037",   // RFC: 69279037
            "20000000000, 353130"    // RFC: 65353130
    })
    void codesMatchRfc6238TestVectors(long epochSeconds, String expectedCode) {
        assertThat(TotpService.codeAt(RFC_KEY, epochSeconds / 30)).isEqualTo(expectedCode);
        assertThat(Base32.encode(RFC_KEY)).isEqualTo(RFC_SECRET);

        var matched = at(epochSeconds).verify(RFC_SECRET, expectedCode);

        assertThat(matched).hasValue(epochSeconds / 30);   // returns the time step it matched
    }

    // ---------- clock drift: one step before and after is fine, two is not ----------

    @Test
    void codeFromThePreviousStepIsAccepted() {
        // the code for time 1111111111 (step 37037037), checked 30 seconds later
        assertThat(at(1111111111L + 30).verify(RFC_SECRET, "050471")).hasValue(37037037L);
    }

    @Test
    void codeFromTheNextStepIsAccepted() {
        // the phone's clock is a little ahead of the server's
        assertThat(at(1111111111L - 30).verify(RFC_SECRET, "050471")).hasValue(37037037L);
    }

    @Test
    void expiredCodeIsRejected() {
        assertThat(at(1111111111L + 60).verify(RFC_SECRET, "050471")).isEmpty();
        assertThat(at(1111111111L + 3600).verify(RFC_SECRET, "050471")).isEmpty();
    }

    @Test
    void codeTooFarInTheFutureIsRejected() {
        assertThat(at(1111111111L - 60).verify(RFC_SECRET, "050471")).isEmpty();
    }

    @Test
    void wrongCodeIsRejected() {
        assertThat(at(59).verify(RFC_SECRET, "287083")).isEmpty();
        assertThat(at(59).verify(RFC_SECRET, "000000")).isEmpty();
    }

    @Test
    void correctCodeForAnotherSecretIsRejected() {
        var service = at(59);
        var otherSecret = service.generateSecret();

        assertThat(service.verify(otherSecret, "287082")).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {
            "28708",          // 5 digits
            "2870820",        // 7 digits
            "28708a",         // a letter
            " 287082",        // space
            "287082\n",       // control character
            "287082\u0000",   // NUL byte
            "２８７０８２",     // full-width digits: digits in Unicode, but not ASCII
            "-28708"
    })
    void malformedCodeIsRejected(String code) {
        assertThat(at(59).verify(RFC_SECRET, code)).isEmpty();
    }

    // ---------- secrets and the otpauth URL ----------

    @Test
    void generatedSecretIs160RandomBitsInBase32() {
        var service = at(59);
        var secrets = new HashSet<String>();

        for (int i = 0; i < 100; i++) {
            var secret = service.generateSecret();
            assertThat(secret).matches("[A-Z2-7]{32}");
            assertThat(Base32.decode(secret)).hasSize(TotpService.SECRET_BYTES);
            secrets.add(secret);
        }

        assertThat(secrets).hasSize(100);   // never the same secret twice
    }

    @Test
    void generatedSecretWorksWithVerify() {
        var service = at(1_800_000_000L);
        var secret = service.generateSecret();
        var code = TotpService.codeAt(Base32.decode(secret), service.currentStep());

        assertThat(service.verify(secret, code)).hasValue(service.currentStep());
    }

    @Test
    void otpauthUrlHasTheFormatAuthenticatorAppsExpect() {
        var url = at(59).otpauthUrl("alice@test.com", RFC_SECRET);

        assertThat(url).isEqualTo("otpauth://totp/Jiggly:alice%40test.com?secret=" + RFC_SECRET
                + "&issuer=Jiggly&algorithm=SHA1&digits=6&period=30");
    }

    @Test
    void otpauthUrlEncodesTheEmailSoItCantInjectParameters() {
        var url = at(59).otpauthUrl("a&secret=EVIL?x y@test.com", RFC_SECRET);

        assertThat(url).startsWith("otpauth://totp/Jiggly:a%26secret%3DEVIL%3Fx%20y%40test.com?secret=" + RFC_SECRET);
        assertThat(url).containsOnlyOnce("secret=");
    }

    // ---------- Base32 (RFC 4648 test vectors) ----------

    @ParameterizedTest(name = "\"{0}\" <-> {1}")
    @CsvSource({
            "f,      MY",
            "fo,     MZXQ",
            "foo,    MZXW6",
            "foob,   MZXW6YQ",
            "fooba,  MZXW6YTB",
            "foobar, MZXW6YTBOI"
    })
    void base32MatchesRfc4648(String plain, String encoded) {
        var bytes = plain.getBytes(StandardCharsets.US_ASCII);

        assertThat(Base32.encode(bytes)).isEqualTo(encoded);
        assertThat(Base32.decode(encoded)).isEqualTo(bytes);
        assertThat(Base32.decode(encoded + "=")).isEqualTo(bytes);   // padding is accepted when decoding
    }

    @ParameterizedTest
    @ValueSource(strings = {"mzxw6", "MZXW1", "MZ=XW", "MZ XW"})
    void base32RejectsCharactersOutsideTheAlphabet(String text) {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> Base32.decode(text))
                .isInstanceOf(IllegalArgumentException.class);
    }
}

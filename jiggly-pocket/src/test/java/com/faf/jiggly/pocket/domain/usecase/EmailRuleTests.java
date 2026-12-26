package com.faf.jiggly.pocket.domain.usecase;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** D.1: which addresses a new account may have. No Spring, no Docker. */
class EmailRuleTests {

    @ParameterizedTest
    @ValueSource(strings = {"bob@test.com", "Bob.Smith@Example.COM", "a@b.md", "first.last+jiggly@mail.uni-example.co.uk",
            "user_1%x@a-b.example", "alexandru.example@isa.utm.md", "1@2.org"})
    void normalAddressesAreFine(String email) {
        assertThat(EmailRule.isValid(email)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "bob@test.com'", "bob@test.com0w45pz4p", "zj{@3079*7459}zj",             // registered by the ZAP scan once
            "\"<img src=x onerror=alert(1)>\"@x.com", "<b>@x.com", "a b@x.com", "\"a b\"@x.com",
            "bob@test", "bob@localhost", "bob@127.0.0.1", "bob@[127.0.0.1]", "bob@.com", "bob@test..com", "bob@test.com.",
            "bob@-test.com", "bob@test-.com", "bob@test.c", "bob@te_st.com",
            ".bob@test.com", "bob.@test.com", "b..ob@test.com", "@test.com", "bob@", "bob", "", "a@b@test.com",
            "bob@test.com\n", " bob@test.com", "bob@test.com,eve@test.com", "b\u043eb@test.com"})   // the last one: a Cyrillic "o"
    void oddAddressesAreNot(String email) {
        assertThat(EmailRule.isValid(email)).isFalse();
    }

    @Test
    void lengthLimits() {
        assertThat(EmailRule.isValid("a".repeat(64) + "@test.com")).isTrue();
        assertThat(EmailRule.isValid("a".repeat(65) + "@test.com")).isFalse();
        assertThat(EmailRule.isValid("a@" + "b".repeat(63) + ".com")).isTrue();
        assertThat(EmailRule.isValid("a@" + "b".repeat(64) + ".com")).isFalse();
    }

    /** Some patterns take minutes for a crafted text (ReDoS). This one must not. */
    @Test
    @Timeout(2)
    void craftedInputIsCheckedQuickly() {
        for (var evil : new String[] {"a.".repeat(100) + "!", "a@" + "a.".repeat(120) + "!", "a@" + "a-".repeat(120) + "!", "-".repeat(254)}) {
            for (int i = 0; i < 1000; i++) {
                assertThat(EmailRule.isValid(evil)).isFalse();
            }
        }
    }
}

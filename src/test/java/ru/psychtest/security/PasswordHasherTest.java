package ru.psychtest.security;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PasswordHasherTest {
    @Test
    void verifiesPasswordAgainstSaltedHash() {
        char[] password = "example-test-password".toCharArray();
        String hash = PasswordHasher.hash(password);

        assertTrue(PasswordHasher.verify(password, hash));
        assertFalse(PasswordHasher.verify("different-password".toCharArray(), hash));
        assertFalse(PasswordHasher.verify(password, "invalid"));
    }
}

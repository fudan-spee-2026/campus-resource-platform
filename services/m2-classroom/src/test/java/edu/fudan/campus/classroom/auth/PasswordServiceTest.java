package edu.fudan.campus.classroom.auth;

import edu.fudan.campus.classroom.config.IdentityFoundationConfig;
import edu.fudan.campus.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

class PasswordServiceTest {
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private final PasswordService service = new PasswordService(encoder);

    @Test
    void hashesWithIndependentSaltsAndVerifiesOnlyTheCorrectPassword() {
        String password = "example-private-passphrase";
        String first = service.hash(password);
        String second = service.hash(password);
        assertNotEquals(password, first);
        assertNotEquals(first, second);
        assertTrue(service.matches(password, first));
        assertTrue(service.matches(password, second));
        assertFalse(service.matches("another-valid-passphrase", first));
    }

    @Test
    void rejectsTheBcryptTruncationBoundaryOnVerification() {
        String prefix = "x".repeat(72);
        String encoded = service.hash(prefix);
        assertTrue(service.matches(prefix, encoded));
        assertFalse(service.matches(prefix + "y", encoded));
        assertThrows(BusinessException.class, () -> service.hash(prefix + "y"));
    }

    @Test
    void doesNotTrimOrNormalizeThePassword() {
        String password = "  significant spaces  ";
        String encoded = service.hash(password);
        assertTrue(service.matches(password, encoded));
        assertFalse(service.matches(password.trim(), encoded));
    }

    @Test
    void newPasswordRulesDoNotLockOutAnExistingShorterHash() {
        String existingHash = encoder.encode("old-pass");
        assertTrue(service.matches("old-pass", existingHash));
        assertThrows(BusinessException.class, () -> service.hash("old-pass"));
    }

    @Test
    void malformedOrMissingCredentialsDoNotAuthenticate() {
        String encoded = service.hash("valid-private-passphrase");
        assertFalse(service.matches(null, encoded));
        assertFalse(service.matches(Character.toString((char) 0xD800), encoded));
        assertFalse(service.matches("valid-private-passphrase", null));
        assertFalse(service.matches("valid-private-passphrase", ""));
        assertFalse(service.matches("valid-private-passphrase", "invalid-hash"));
    }

    @Test
    void productionConfigurationUsesBcryptCostTwelve() {
        PasswordService configured = new PasswordService(new IdentityFoundationConfig().passwordEncoder());
        String encoded = configured.hash("example-private-passphrase");
        assertTrue(encoded.startsWith("$2a$12$"));
        assertTrue(configured.matches("example-private-passphrase", encoded));
    }
}

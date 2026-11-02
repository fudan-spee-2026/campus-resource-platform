package edu.fudan.campus.classroom.auth;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

/** M2-private password hashing; contains no JWT or cross-module behavior. */
@Service
public class PasswordService {
    private final PasswordEncoder encoder;

    public PasswordService(PasswordEncoder encoder) {
        this.encoder = encoder;
    }

    public String hash(String password) {
        PasswordPolicy.validateNewPassword(password);
        return encoder.encode(password);
    }

    public boolean matches(String password, String encoded) {
        if (!PasswordPolicy.canVerify(password) || encoded == null || encoded.isBlank()) {
            return false;
        }
        try {
            return encoder.matches(password, encoded);
        } catch (IllegalArgumentException invalidStoredHash) {
            return false;
        }
    }
}

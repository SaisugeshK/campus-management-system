package com.college.identity.service;

import com.college.identity.domain.AuthToken;
import com.college.identity.domain.AuthTokenRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;

/** Issues and consumes single-use secrets. The raw secret is returned once and only its hash is persisted. */
@Service
public class TokenService {

    private static final SecureRandom RANDOM = new SecureRandom();

    private final AuthTokenRepository tokens;

    public TokenService(AuthTokenRepository tokens) {
        this.tokens = tokens;
    }

    /** Issues a new token, invalidating any outstanding token of the same purpose for the user. */
    @Transactional
    public String issue(UUID userId, AuthToken.Purpose purpose, Duration ttl) {
        tokens.invalidateOutstanding(userId, purpose, Instant.now());
        boolean otp = purpose == AuthToken.Purpose.EMAIL_OTP;
        String raw = otp ? numericOtp() : randomSecret();
        AuthToken t = new AuthToken();
        t.setUserId(userId);
        t.setPurpose(purpose);
        // Short OTPs collide across users, so they are hashed within the user's scope.
        t.setTokenHash(otp ? hash(raw + ":" + userId, purpose) : hash(raw, purpose));
        t.setExpiresAt(Instant.now().plus(ttl));
        tokens.save(t);
        return raw;
    }

    /** Consumes a token exactly once; returns the owning user id when valid. */
    @Transactional
    public Optional<UUID> consume(String raw, AuthToken.Purpose purpose) {
        if (raw == null || raw.isBlank() || raw.length() > 200) return Optional.empty();
        Optional<AuthToken> found = tokens.findByTokenHash(hash(raw.trim(), purpose));
        if (found.isEmpty()) return Optional.empty();
        AuthToken t = found.get();
        Instant now = Instant.now();
        if (t.getPurpose() != purpose || !t.isUsable(now)) return Optional.empty();
        t.setUsedAt(now);
        tokens.save(t);
        return Optional.of(t.getUserId());
    }

    /** Consumes a one-time passcode issued to a specific user. */
    @Transactional
    public boolean consumeOtp(UUID userId, String code) {
        if (code == null || !code.trim().matches("\\d{6}")) return false;
        return consume(code.trim() + ":" + userId, AuthToken.Purpose.EMAIL_OTP).filter(userId::equals).isPresent();
    }

    /** Validates without consuming (e.g. to show the invitation form before the password is chosen). */
    @Transactional(readOnly = true)
    public Optional<UUID> peek(String raw, AuthToken.Purpose purpose) {
        if (raw == null || raw.isBlank() || raw.length() > 200) return Optional.empty();
        return tokens.findByTokenHash(hash(raw.trim(), purpose))
                .filter(t -> t.getPurpose() == purpose && t.isUsable(Instant.now()))
                .map(AuthToken::getUserId);
    }

    private static String randomSecret() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String numericOtp() {
        return String.format("%06d", RANDOM.nextInt(1_000_000));
    }

    /** Domain-separated SHA-256 of the secret; the secret itself has 256 bits of entropy (OTPs are rate limited). */
    static String hash(String raw, AuthToken.Purpose purpose) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            md.update(purpose.name().getBytes(StandardCharsets.UTF_8));
            md.update((byte) ':');
            return HexFormat.of().formatHex(md.digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

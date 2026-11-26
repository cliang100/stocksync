package com.stocksync.stocksync.auth;

import com.stocksync.stocksync.user.User;
import com.stocksync.stocksync.user.UserRepository;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Base64;
import java.util.HexFormat;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** One-time links that prove a user owns their email address. */
@Service
public class EmailVerification {

    private static final Duration LINK_LIFETIME = Duration.ofHours(24);

    private final SecureRandom random = new SecureRandom();
    private final UserRepository userRepository;
    private final VerificationMailer mailer;

    public EmailVerification(UserRepository userRepository, VerificationMailer mailer) {
        this.userRepository = userRepository;
        this.mailer = mailer;
    }

    /** Emails the user a new link. Any earlier link stops working. */
    public void sendLink(User user) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        user.setVerificationTokenHash(hash(token));
        user.setVerificationExpiresAt(OffsetDateTime.now().plus(LINK_LIFETIME));
        userRepository.save(user);
        mailer.send(user.getEmail(), token);
    }

    /** Returns false if the link is unknown, already used or expired. */
    @Transactional
    public boolean verify(String token) {
        return userRepository.findByVerificationTokenHash(hash(token))
                .filter(user -> user.getVerificationExpiresAt().isAfter(OffsetDateTime.now()))
                .map(user -> {
                    user.setEmailVerifiedAt(OffsetDateTime.now());
                    user.setVerificationTokenHash(null);
                    user.setVerificationExpiresAt(null);
                    return true;
                })
                .orElse(false);
    }

    // Only the hash is stored, so a leaked database doesn't hand out working links.
    private static String hash(String token) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

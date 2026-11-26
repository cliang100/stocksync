package com.stocksync.stocksync.auth;

import com.stocksync.stocksync.common.ErrorResponse;
import com.stocksync.stocksync.common.RateLimiter;
import com.stocksync.stocksync.user.User;
import com.stocksync.stocksync.user.UserRepository;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** The signed-in user's own account. */
@RestController
@RequestMapping("/account")
public class AccountController {

    private final UserRepository userRepository;
    private final EmailVerification verification;
    private final RateLimiter rateLimiter;
    private final int emailsPerHour;

    public AccountController(UserRepository userRepository,
                             EmailVerification verification,
                             RateLimiter rateLimiter,
                             @Value("${stocksync.rate-limit.verification-emails-per-hour}") int emailsPerHour) {
        this.userRepository = userRepository;
        this.verification = verification;
        this.rateLimiter = rateLimiter;
        this.emailsPerHour = emailsPerHour;
    }

    @GetMapping
    public AccountResponse get(@AuthenticationPrincipal Jwt jwt) {
        User user = currentUser(jwt);
        return new AccountResponse(user.getEmail(), user.isVerified());
    }

    @PostMapping("/verification-email")
    public ResponseEntity<?> resendVerification(@AuthenticationPrincipal Jwt jwt) {
        User user = currentUser(jwt);
        if (user.isVerified()) {
            return ErrorResponse.entity(HttpStatus.CONFLICT, "Your email is already verified");
        }
        rateLimiter.check("verification-email:" + user.getId(), emailsPerHour, Duration.ofHours(1));
        verification.sendLink(user);
        return ResponseEntity.noContent().build();
    }

    private User currentUser(Jwt jwt) {
        return userRepository.findById(Long.parseLong(jwt.getSubject())).orElseThrow();
    }
}

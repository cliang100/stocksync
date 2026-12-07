package com.stocksync.stocksync.auth;

import com.stocksync.stocksync.common.ErrorResponse;
import com.stocksync.stocksync.common.RateLimiter;
import com.stocksync.stocksync.user.User;
import com.stocksync.stocksync.user.UserRepository;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Locale;
import java.util.UUID;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/auth")
public class AuthController {

    private final UserRepository userRepository;
    private final BCryptPasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final EmailVerification verification;
    private final RateLimiter rateLimiter;
    private final int signupsPerHour;
    private final int loginsPerMinute;
    private final int demosPerHour;
    private final String dummyHash;

    public AuthController(UserRepository userRepository,
                          BCryptPasswordEncoder passwordEncoder,
                          JwtEncoder jwtEncoder,
                          EmailVerification verification,
                          RateLimiter rateLimiter,
                          @Value("${stocksync.rate-limit.signups-per-hour}") int signupsPerHour,
                          @Value("${stocksync.rate-limit.logins-per-minute}") int loginsPerMinute,
                          @Value("${stocksync.rate-limit.demos-per-hour}") int demosPerHour) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.verification = verification;
        this.rateLimiter = rateLimiter;
        this.signupsPerHour = signupsPerHour;
        this.loginsPerMinute = loginsPerMinute;
        this.demosPerHour = demosPerHour;
        this.dummyHash = passwordEncoder.encode("not-a-real-password");
    }

    @PostMapping("/signup")
    public ResponseEntity<?> signup(@Valid @RequestBody SignupRequest request, HttpServletRequest http) {
        rateLimiter.check("signup:" + http.getRemoteAddr(), signupsPerHour, Duration.ofHours(1));
        String email = normalize(request.email());
        if (userRepository.findByEmail(email).isPresent()) {
            return ErrorResponse.entity(HttpStatus.CONFLICT, "Email already in use");
        }

        User user = new User();
        user.setEmail(email);
        user.setPasswordHash(passwordEncoder.encode(request.password()));
        user = userRepository.saveAndFlush(user);
        verification.sendLink(user);

        return ResponseEntity.status(HttpStatus.CREATED).body(new SignupResponse(user.getId(), user.getEmail()));
    }

    @PostMapping("/login")
    public ResponseEntity<?> login(@Valid @RequestBody LoginRequest request, HttpServletRequest http) {
        rateLimiter.check("login:" + http.getRemoteAddr(), loginsPerMinute, Duration.ofMinutes(1));
        User user = userRepository.findByEmail(normalize(request.email())).orElse(null);
        // Hash even for unknown emails so response time doesn't reveal which accounts exist.
        String hash = user != null ? user.getPasswordHash() : dummyHash;
        if (!passwordEncoder.matches(request.password(), hash) || user == null) {
            return ErrorResponse.entity(HttpStatus.UNAUTHORIZED, "Invalid email or password");
        }

        String token = issueToken(user.getId());
        return ResponseEntity.ok(new LoginResponse(token));
    }

    /** The link from the verification email. Works without signing in, since it may be opened on another device. */
    @PostMapping("/verify")
    public ResponseEntity<?> verify(@Valid @RequestBody VerifyEmailRequest request) {
        if (!verification.verify(request.token())) {
            return ErrorResponse.entity(HttpStatus.BAD_REQUEST, "This verification link is invalid or has expired");
        }
        return ResponseEntity.noContent().build();
    }

    /** Creates a throwaway account and signs it in, so visitors can try the app without registering. */
    @PostMapping("/demo")
    public ResponseEntity<LoginResponse> demo(HttpServletRequest http) {
        rateLimiter.check("demo:" + http.getRemoteAddr(), demosPerHour, Duration.ofHours(1));

        User user = new User();
        user.setEmail("demo-" + UUID.randomUUID().toString().substring(0, 12) + "@demo.stocksync.dev");
        // Nobody knows this password; the account is only reachable through the token returned here.
        user.setPasswordHash(passwordEncoder.encode(UUID.randomUUID().toString()));
        user.setEmailVerifiedAt(OffsetDateTime.now()); // there's no inbox to verify
        user.setDemo(true); // DemoCleanup deletes it after a day
        user = userRepository.saveAndFlush(user);

        return ResponseEntity.status(HttpStatus.CREATED).body(new LoginResponse(issueToken(user.getId())));
    }

    private static String normalize(String email) {
        return email.trim().toLowerCase(Locale.ROOT);
    }

    private String issueToken(Long userId) {
        Instant now = Instant.now();
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("stocksync")
                .subject(String.valueOf(userId))
                .issuedAt(now)
                .expiresAt(now.plusSeconds(3600))
                .build();
        return jwtEncoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();
    }
}

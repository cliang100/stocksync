package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.stocksync.stocksync.auth.VerificationMailer;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Account protections. Each test sends from its own IP or account so rate limits don't leak between tests. */
@Testcontainers
@SpringBootTest(properties = {
        "stocksync.rate-limit.signups-per-hour=2",
        "stocksync.rate-limit.logins-per-minute=3",
        "stocksync.rate-limit.writes-per-minute=5"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AuthHardeningTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    MockMvc mockMvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoSpyBean
    VerificationMailer mailer;

    @Test
    void signupsAreLimitedPerIp() throws Exception {
        signup("10.0.0.1", "limit1@example.com").andExpect(status().isCreated());
        signup("10.0.0.1", "limit2@example.com").andExpect(status().isCreated());
        signup("10.0.0.1", "limit3@example.com")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"))
                .andExpect(jsonPath("$.message").value("Too many attempts. Try again later."));
        signup("10.0.0.2", "limit3@example.com").andExpect(status().isCreated());
    }

    @Test
    void loginsAreLimitedPerIp() throws Exception {
        for (int i = 0; i < 3; i++) {
            login("10.0.1.1", "guess@example.com", "wrong-password-" + i).andExpect(status().isUnauthorized());
        }
        login("10.0.1.1", "guess@example.com", "wrong-password-3").andExpect(status().isTooManyRequests());
    }

    @Test
    void disposableEmailDomainsAreRejected() throws Exception {
        for (String email : new String[] {"temp@mailinator.com", "temp@inbox.YOPMAIL.com"}) {
            signup("10.0.2.1", email)
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.fieldErrors.email").value("use a permanent email address, not a disposable one"));
        }
        signup("10.0.2.1", "temp@notmailinator.com").andExpect(status().isCreated());
    }

    @Test
    void verifyingTheEmailUnlocksChannels() throws Exception {
        signup("10.0.3.1", "verify@example.com").andExpect(status().isCreated());
        String token = lastLinkFor("verify@example.com");
        String jwt = loginToken("10.0.3.1", "verify@example.com");

        mockMvc.perform(get("/account").headers(bearer(jwt)))
                .andExpect(jsonPath("$.email").value("verify@example.com"))
                .andExpect(jsonPath("$.verified").value(false));
        mockMvc.perform(put("/channels/SHOPIFY").headers(bearer(jwt)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.message").value("Verify your email address to connect sales channels"));

        verifyLink(token).andExpect(status().isNoContent());
        verifyLink(token).andExpect(status().isBadRequest()); // links work once

        mockMvc.perform(get("/account").headers(bearer(jwt))).andExpect(jsonPath("$.verified").value(true));
        mockMvc.perform(put("/channels/SHOPIFY").headers(bearer(jwt))).andExpect(status().isNoContent());
        mockMvc.perform(post("/account/verification-email").headers(bearer(jwt))).andExpect(status().isConflict());
    }

    @Test
    void expiredAndUnknownLinksAreRejected() throws Exception {
        signup("10.0.4.1", "expired@example.com").andExpect(status().isCreated());
        String token = lastLinkFor("expired@example.com");
        jdbc.update("UPDATE users SET verification_expires_at = NOW() - INTERVAL '1 minute' WHERE email = ?",
                "expired@example.com");

        verifyLink(token)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("This verification link is invalid or has expired"));
        verifyLink("not-a-real-token").andExpect(status().isBadRequest());
    }

    @Test
    void resendingReplacesTheLinkAndIsLimited() throws Exception {
        signup("10.0.5.1", "resend@example.com").andExpect(status().isCreated());
        String first = lastLinkFor("resend@example.com");
        String jwt = loginToken("10.0.5.1", "resend@example.com");

        for (int i = 0; i < 3; i++) {
            mockMvc.perform(post("/account/verification-email").headers(bearer(jwt))).andExpect(status().isNoContent());
        }
        mockMvc.perform(post("/account/verification-email").headers(bearer(jwt))).andExpect(status().isTooManyRequests());

        String latest = lastLinkFor("resend@example.com");
        assertThat(latest).isNotEqualTo(first);
        verifyLink(first).andExpect(status().isBadRequest());
        verifyLink(latest).andExpect(status().isNoContent());
    }

    @Test
    void writesAreLimitedPerAccount() throws Exception {
        String jwt = demoToken();
        for (int i = 0; i < 5; i++) {
            createProduct(jwt, "W" + i).andExpect(status().isCreated());
        }
        createProduct(jwt, "W5")
                .andExpect(status().isTooManyRequests())
                .andExpect(header().exists("Retry-After"));
        mockMvc.perform(get("/products").headers(bearer(jwt))).andExpect(status().isOk()); // reads don't count
        createProduct(demoToken(), "W5").andExpect(status().isCreated()); // other accounts have their own limit
    }

    private String demoToken() throws Exception {
        String body = send("10.0.6.1", "/auth/demo", "{}").andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private ResultActions createProduct(String jwt, String sku) throws Exception {
        return mockMvc.perform(post("/products").headers(bearer(jwt))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"sku\":\"" + sku + "\",\"name\":\"Mug\",\"onHand\":1}"));
    }

    private String lastLinkFor(String email) {
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(mailer, atLeastOnce()).send(eq(email), token.capture());
        return token.getValue(); // the most recent call
    }

    private ResultActions verifyLink(String token) throws Exception {
        return send("10.0.9.9", "/auth/verify", "{\"token\":\"" + token + "\"}");
    }

    private String loginToken(String ip, String email) throws Exception {
        String body = login(ip, email, "password123").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(body, "$.token");
    }

    private static HttpHeaders bearer(String jwt) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwt);
        return headers;
    }

    private ResultActions signup(String ip, String email) throws Exception {
        return send(ip, "/auth/signup", "{\"email\":\"" + email + "\",\"password\":\"password123\"}");
    }

    private ResultActions login(String ip, String email, String password) throws Exception {
        return send(ip, "/auth/login", "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}");
    }

    private ResultActions send(String ip, String path, String json) throws Exception {
        return mockMvc.perform(post(path)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .with(request -> {
                    request.setRemoteAddr(ip);
                    return request;
                }));
    }
}

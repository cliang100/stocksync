package com.stocksync.stocksync;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/** Signup and login protections. Each test sends from its own IP so rate limits don't leak between tests. */
@Testcontainers
@SpringBootTest(properties = {
        "stocksync.rate-limit.signups-per-hour=2",
        "stocksync.rate-limit.logins-per-minute=3"})
@ActiveProfiles("test")
@AutoConfigureMockMvc
class AuthHardeningTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    MockMvc mockMvc;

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

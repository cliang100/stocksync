package com.stocksync.stocksync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers
@SpringBootTest
@ActiveProfiles("test")
class SchemaConstraintTests {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer(DockerImageName.parse("postgres:17"));

    @Autowired
    JdbcTemplate jdbc;

    private static int userSeq;
    private Long ownerId;

    @BeforeEach
    void createOwner() {
        ownerId = jdbc.queryForObject(
                "INSERT INTO users (email, password_hash) VALUES (?, ?) RETURNING id",
                (rs, rowNum) -> rs.getLong(1), "schema-owner" + userSeq++ + "@example.com", "hash");
    }

    @Test
    void migrationAppliesAndValidatePasses() {
        // Context booting means Flyway ran the migration and Hibernate ddl-auto=validate succeeded.
        Integer tableCount = jdbc.queryForObject(
                "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'public'",
                (rs, rowNum) -> rs.getInt(1));
        assertThat(tableCount).isGreaterThanOrEqualTo(5);
    }

    @Test
    void reservedCannotExceedOnHand() {
        Long productId = jdbc.queryForObject(
                "INSERT INTO products (sku, name, owner_id) VALUES (?, ?, ?) RETURNING id",
                (rs, rowNum) -> rs.getLong(1), "SKU-RESERVE", "Widget", ownerId);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO inventory (product_id, on_hand, reserved) VALUES (?, ?, ?)",
                productId, 5, 10))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void onHandCannotBeNegative() {
        Long productId = jdbc.queryForObject(
                "INSERT INTO products (sku, name, owner_id) VALUES (?, ?, ?) RETURNING id",
                (rs, rowNum) -> rs.getLong(1), "SKU-NEG", "Widget", ownerId);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO inventory (product_id, on_hand, reserved) VALUES (?, ?, ?)",
                productId, -1, 0))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void duplicateChannelAndExternalOrderIdRejected() {
        jdbc.update(
                "INSERT INTO orders (channel, external_order_id, status, owner_id) VALUES (?, ?, ?, ?)",
                "shopify", "EXT-1", "CONFIRMED", ownerId);
        assertThatThrownBy(() -> jdbc.update(
                "INSERT INTO orders (channel, external_order_id, status, owner_id) VALUES (?, ?, ?, ?)",
                "shopify", "EXT-1", "CONFIRMED", ownerId))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}

package com.stocksync.stocksync.sync;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;

import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/** Plain SQL, because claiming work needs FOR UPDATE SKIP LOCKED. */
@Repository
public class ChannelSyncRepository {

    /** A listing the worker has claimed, with the stock to push read in the same statement. */
    public record Claim(long productId, Channel channel, long seq, int attempts, long ownerId, String sku, int available) {
    }

    public record Listing(long productId, Channel channel, String status, Integer syncedQuantity,
                          OffsetDateTime syncedAt, String lastError) {
    }

    public record Counts(Channel channel, int synced, int pending, int failed) {
    }

    private final NamedParameterJdbcTemplate jdbc;

    public ChannelSyncRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<Channel> connectedChannels(long ownerId) {
        return jdbc.query("SELECT channel FROM channel_connections WHERE owner_id = :owner ORDER BY channel",
                new MapSqlParameterSource("owner", ownerId),
                (rs, i) -> Channel.valueOf(rs.getString(1)));
    }

    /** Returns false when the channel was already connected. */
    public boolean connect(long ownerId, Channel channel) {
        var params = new MapSqlParameterSource("owner", ownerId).addValue("channel", channel.name());
        int added = jdbc.update("""
                INSERT INTO channel_connections (owner_id, channel) VALUES (:owner, :channel)
                ON CONFLICT DO NOTHING""", params);
        jdbc.update("""
                INSERT INTO channel_listings (product_id, channel)
                SELECT id, :channel FROM products WHERE owner_id = :owner
                ON CONFLICT DO NOTHING""", params);
        return added == 1;
    }

    public void disconnect(long ownerId, Channel channel) {
        var params = new MapSqlParameterSource("owner", ownerId).addValue("channel", channel.name());
        jdbc.update("""
                DELETE FROM channel_listings l USING products p
                WHERE p.id = l.product_id AND p.owner_id = :owner AND l.channel = :channel""", params);
        jdbc.update("DELETE FROM channel_connections WHERE owner_id = :owner AND channel = :channel", params);
    }

    /** Creates a pending listing on every connected channel for a new product. */
    public void addProduct(long ownerId, long productId) {
        jdbc.update("""
                INSERT INTO channel_listings (product_id, channel)
                SELECT :product, channel FROM channel_connections WHERE owner_id = :owner""",
                new MapSqlParameterSource("owner", ownerId).addValue("product", productId));
    }

    public void removeProduct(long productId) {
        jdbc.update("DELETE FROM channel_listings WHERE product_id = :product",
                new MapSqlParameterSource("product", productId));
    }

    /** Call in the same transaction as the stock change, so the change and the need to push commit together. */
    public void markDirty(Collection<Long> productIds) {
        if (productIds.isEmpty()) {
            return;
        }
        jdbc.update("""
                UPDATE channel_listings
                SET dirty_seq = dirty_seq + 1, status = 'PENDING', attempts = 0, next_attempt_at = NOW()
                WHERE product_id IN (:ids)""", new MapSqlParameterSource("ids", productIds));
    }

    public int retryFailed(long ownerId, Channel channel) {
        return jdbc.update("""
                UPDATE channel_listings l SET status = 'PENDING', attempts = 0, next_attempt_at = NOW()
                FROM products p
                WHERE p.id = l.product_id AND p.owner_id = :owner AND l.channel = :channel AND l.status = 'FAILED'""",
                new MapSqlParameterSource("owner", ownerId).addValue("channel", channel.name()));
    }

    /**
     * Claims due listings by pushing next_attempt_at past the lease. Rows another worker holds are
     * skipped, and a claim from a worker that died runs out and becomes due again.
     */
    public List<Claim> claimDue(int limit, Duration lease) {
        return jdbc.query("""
                WITH due AS (
                    SELECT product_id, channel FROM channel_listings
                    WHERE status = 'PENDING' AND next_attempt_at <= NOW()
                    ORDER BY next_attempt_at
                    LIMIT :limit
                    FOR UPDATE SKIP LOCKED
                )
                UPDATE channel_listings l
                SET next_attempt_at = NOW() + make_interval(secs => :lease)
                FROM due, products p, inventory i
                WHERE l.product_id = due.product_id AND l.channel = due.channel
                  AND p.id = l.product_id AND i.product_id = l.product_id
                RETURNING l.product_id, l.channel, l.dirty_seq, l.attempts, p.owner_id, p.sku,
                          i.on_hand - i.reserved AS available""",
                new MapSqlParameterSource("limit", limit).addValue("lease", lease.toSeconds()),
                (rs, i) -> new Claim(rs.getLong("product_id"), Channel.valueOf(rs.getString("channel")),
                        rs.getLong("dirty_seq"), rs.getInt("attempts"), rs.getLong("owner_id"),
                        rs.getString("sku"), rs.getInt("available")));
    }

    /**
     * Records a successful push. It only counts as synced if no stock change happened since the
     * claim; otherwise the listing stays pending and goes out again right away.
     */
    public void recordSuccess(Claim claim) {
        jdbc.update("""
                UPDATE channel_listings
                SET synced_seq = :seq, synced_quantity = :qty, synced_at = NOW(), attempts = 0, last_error = NULL,
                    status = CASE WHEN dirty_seq = :seq THEN 'SYNCED' ELSE 'PENDING' END,
                    next_attempt_at = NOW()
                WHERE product_id = :product AND channel = :channel AND synced_seq < :seq""",
                keyOf(claim).addValue("seq", claim.seq()).addValue("qty", claim.available()));
    }

    /** Schedules a retry, or gives up after maxAttempts unless the stock changed in the meantime. */
    public void recordFailure(Claim claim, String error, Duration retryIn, int maxAttempts) {
        jdbc.update("""
                UPDATE channel_listings
                SET attempts = attempts + 1, last_error = :error,
                    status = CASE WHEN dirty_seq = :seq AND attempts + 1 >= :max THEN 'FAILED' ELSE 'PENDING' END,
                    next_attempt_at = NOW() + make_interval(secs => :retry)
                WHERE product_id = :product AND channel = :channel AND status = 'PENDING'""",
                keyOf(claim).addValue("seq", claim.seq()).addValue("error", error)
                        .addValue("max", maxAttempts).addValue("retry", retryIn.toSeconds()));
    }

    public List<Listing> listings(Collection<Long> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return jdbc.query("""
                SELECT product_id, channel, status, synced_quantity, synced_at, last_error
                FROM channel_listings WHERE product_id IN (:ids) ORDER BY channel""",
                new MapSqlParameterSource("ids", productIds),
                (rs, i) -> new Listing(rs.getLong("product_id"), Channel.valueOf(rs.getString("channel")),
                        rs.getString("status"), (Integer) rs.getObject("synced_quantity"),
                        rs.getObject("synced_at", OffsetDateTime.class), rs.getString("last_error")));
    }

    public List<Counts> counts(long ownerId) {
        return jdbc.query("""
                SELECT c.channel,
                       count(*) FILTER (WHERE l.status = 'SYNCED') AS synced,
                       count(*) FILTER (WHERE l.status = 'PENDING') AS pending,
                       count(*) FILTER (WHERE l.status = 'FAILED') AS failed
                FROM channel_connections c
                LEFT JOIN products p ON p.owner_id = c.owner_id
                LEFT JOIN channel_listings l ON l.product_id = p.id AND l.channel = c.channel
                WHERE c.owner_id = :owner
                GROUP BY c.channel""",
                new MapSqlParameterSource("owner", ownerId),
                (rs, i) -> new Counts(Channel.valueOf(rs.getString("channel")),
                        rs.getInt("synced"), rs.getInt("pending"), rs.getInt("failed")));
    }

    private static MapSqlParameterSource keyOf(Claim claim) {
        return new MapSqlParameterSource("product", claim.productId()).addValue("channel", claim.channel().name());
    }
}

package com.stocksync.stocksync.order;

import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByChannelAndExternalOrderIdAndOwnerId(String channel, String externalOrderId, Long ownerId);

    Optional<Order> findByIdAndOwnerId(Long id, Long ownerId);

    // Row lock on the order makes concurrent fulfill and cancel take turns; the loser matches 0 rows.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "UPDATE orders SET status = :to, updated_at = NOW() "
            + "WHERE id = :id AND owner_id = :ownerId AND status = 'CONFIRMED'", nativeQuery = true)
    int finishConfirmed(@Param("id") Long id, @Param("ownerId") Long ownerId, @Param("to") String to);

    interface StatusCount {
        OrderStatus getStatus();

        long getCount();
    }

    @Query("SELECT o.status AS status, COUNT(o) AS count FROM Order o WHERE o.ownerId = :ownerId GROUP BY o.status")
    List<StatusCount> countByStatus(@Param("ownerId") Long ownerId);

    @Query("SELECT o FROM Order o WHERE o.ownerId = :ownerId ORDER BY o.createdAt DESC, o.id DESC")
    Page<Order> findAllByOwnerIdOrderByCreatedAtDesc(@Param("ownerId") Long ownerId, Pageable pageable);
}

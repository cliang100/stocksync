package com.stocksync.stocksync.order;

import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByChannelAndExternalOrderId(String channel, String externalOrderId);

    Optional<Order> findByChannelAndExternalOrderIdAndOwnerId(String channel, String externalOrderId, Long ownerId);

    Optional<Order> findByIdAndOwnerId(Long id, Long ownerId);

    @Query("SELECT o FROM Order o WHERE o.ownerId = :ownerId ORDER BY o.createdAt DESC")
    Page<Order> findAllByOwnerIdOrderByCreatedAtDesc(@Param("ownerId") Long ownerId, Pageable pageable);
}

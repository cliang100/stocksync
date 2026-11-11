package com.stocksync.stocksync;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Optional<Order> findByChannelAndExternalOrderId(String channel, String externalOrderId);
}

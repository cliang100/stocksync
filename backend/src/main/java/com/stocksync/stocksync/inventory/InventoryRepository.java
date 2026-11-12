package com.stocksync.stocksync.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface InventoryRepository extends JpaRepository<Inventory, Long> {

    @Transactional
    @Modifying
    @Query("UPDATE Inventory i SET i.reserved = i.reserved + :qty WHERE i.productId = :productId AND i.onHand - i.reserved >= :qty")
    int reserve(@Param("productId") Long productId, @Param("qty") int qty);
}

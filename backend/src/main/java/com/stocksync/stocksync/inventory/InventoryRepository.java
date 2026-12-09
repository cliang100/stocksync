package com.stocksync.stocksync.inventory;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

public interface InventoryRepository extends JpaRepository<Inventory, Long> {

    @Transactional
    @Modifying
    @Query("UPDATE Inventory i SET i.reserved = i.reserved + :qty, i.version = i.version + 1 "
            + "WHERE i.productId = :productId AND i.onHand - i.reserved >= :qty")
    int reserve(@Param("productId") Long productId, @Param("qty") int qty);

    // One statement, so a reservation can't slip in between the check and the write.
    @Transactional
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Inventory i SET i.onHand = :onHand, i.version = i.version + 1 "
            + "WHERE i.productId = :productId AND i.reserved <= :onHand")
    int setOnHand(@Param("productId") Long productId, @Param("onHand") int onHand);

    @Modifying(clearAutomatically = true)
    @Query("UPDATE Inventory i SET i.reserved = i.reserved - :qty, i.version = i.version + 1 "
            + "WHERE i.productId = :productId AND i.reserved >= :qty")
    int release(@Param("productId") Long productId, @Param("qty") int qty);

    // Shipping: the reserved units leave the warehouse.
    @Modifying(clearAutomatically = true)
    @Query("UPDATE Inventory i SET i.onHand = i.onHand - :qty, i.reserved = i.reserved - :qty, i.version = i.version + 1 "
            + "WHERE i.productId = :productId AND i.reserved >= :qty")
    int ship(@Param("productId") Long productId, @Param("qty") int qty);

    // Conditional, so a reservation can't land between checking and deleting: it waits on the row lock, then finds no row.
    @Modifying(clearAutomatically = true)
    @Query("DELETE FROM Inventory i WHERE i.productId = :productId AND i.reserved = 0")
    int deleteIfUnreserved(@Param("productId") Long productId);

    List<Inventory> findByProductIdIn(List<Long> productIds);
}

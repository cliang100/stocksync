package com.stocksync.stocksync.product;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProductRepository extends JpaRepository<Product, Long> {

    Optional<Product> findByIdAndOwnerId(Long id, Long ownerId);

    boolean existsByIdAndOwnerId(Long id, Long ownerId);

    List<Product> findByOwnerIdOrderById(Long ownerId);

    List<Product> findByOwnerIdAndSkuIn(Long ownerId, Collection<String> skus);

    // Past orders keep their items and quantities; they just no longer point at a product.
    @Modifying
    @Query(value = "UPDATE order_items SET product_id = NULL WHERE product_id = :productId", nativeQuery = true)
    void detachFromOrders(@Param("productId") Long productId);
}

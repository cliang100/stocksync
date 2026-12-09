package com.stocksync.stocksync.product;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ProductRepository extends JpaRepository<Product, Long> {

    Optional<Product> findByIdAndOwnerId(Long id, Long ownerId);

    boolean existsByIdAndOwnerId(Long id, Long ownerId);

    List<Product> findByOwnerIdOrderById(Long ownerId);

    List<Product> findByOwnerIdAndSkuIn(Long ownerId, Collection<String> skus);
}

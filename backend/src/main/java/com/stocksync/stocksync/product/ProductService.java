package com.stocksync.stocksync.product;

import com.stocksync.stocksync.inventory.Inventory;
import com.stocksync.stocksync.inventory.InventoryRepository;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    private final ProductRepository productRepository;
    private final InventoryRepository inventoryRepository;

    public ProductService(ProductRepository productRepository,
                          InventoryRepository inventoryRepository) {
        this.productRepository = productRepository;
        this.inventoryRepository = inventoryRepository;
    }

    @Transactional
    public ProductResponse createProduct(ProductRequest request, Long ownerId) {
        Product product = new Product();
        product.setSku(request.sku());
        product.setName(request.name());
        product.setOwnerId(ownerId);

        try {
            product = productRepository.saveAndFlush(product);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateSkuException(request.sku());
        }

        Inventory inventory = new Inventory();
        inventory.setProductId(product.getId());
        inventory.setProduct(product);
        inventory.setOnHand(request.onHand());
        inventory.setReserved(0);
        inventoryRepository.save(inventory);

        return toResponse(product, inventory);
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> listProducts(Long ownerId) {
        List<Product> products = productRepository.findByOwnerId(ownerId);
        List<Inventory> inventories = inventoryRepository.findAll();
        Map<Long, Inventory> inventoryMap = inventories.stream()
                .collect(Collectors.toMap(inv -> inv.getProductId(), i -> i));

        return products.stream()
                .map(p -> toResponse(p, inventoryMap.get(p.getId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ProductResponse getProduct(Long id, Long ownerId) {
        Product product = productRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new ProductNotFoundException(id));
        Inventory inventory = inventoryRepository.findById(id).orElse(null);
        return toResponse(product, inventory);
    }

    @Transactional
    public ProductResponse updateStock(Long id, Long ownerId, Integer onHand) {
        Product product = productRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new ProductNotFoundException(id));
        Inventory inventory = inventoryRepository.findById(id)
                .orElseThrow(() -> new ProductNotFoundException(id));

        if (onHand < inventory.getReserved()) {
            throw new StockBelowReservedException(id, onHand, inventory.getReserved());
        }

        inventory.setOnHand(onHand);
        inventoryRepository.save(inventory);

        return toResponse(product, inventory);
    }

    private ProductResponse toResponse(Product product, Inventory inventory) {
        Integer onHand = inventory != null ? inventory.getOnHand() : 0;
        Integer reserved = inventory != null ? inventory.getReserved() : 0;
        return new ProductResponse(
                product.getId(),
                product.getSku(),
                product.getName(),
                onHand,
                reserved,
                onHand - reserved
        );
    }
}
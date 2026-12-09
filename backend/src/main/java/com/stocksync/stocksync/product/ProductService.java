package com.stocksync.stocksync.product;

import com.stocksync.stocksync.inventory.Inventory;
import com.stocksync.stocksync.inventory.InventoryRepository;
import com.stocksync.stocksync.sync.ChannelSyncRepository;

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
    private final ChannelSyncRepository channelSync;

    public ProductService(ProductRepository productRepository,
                          InventoryRepository inventoryRepository,
                          ChannelSyncRepository channelSync) {
        this.productRepository = productRepository;
        this.inventoryRepository = inventoryRepository;
        this.channelSync = channelSync;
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
        inventoryRepository.saveAndFlush(inventory);
        channelSync.addProduct(ownerId, product.getId());

        return toResponse(product, inventory, listingsByProduct(List.of(product.getId())).getOrDefault(product.getId(), List.of()));
    }

    @Transactional(readOnly = true)
    public List<ProductResponse> listProducts(Long ownerId) {
        List<Product> products = productRepository.findByOwnerIdOrderById(ownerId);
        Map<Long, Inventory> inventoryMap = inventoryRepository
                .findByProductIdIn(products.stream().map(Product::getId).toList())
                .stream()
                .collect(Collectors.toMap(Inventory::getProductId, inv -> inv));

        Map<Long, List<ProductResponse.ListingStatus>> listings = listingsByProduct(products.stream().map(Product::getId).toList());

        return products.stream()
                .map(p -> toResponse(p, inventoryMap.get(p.getId()), listings.getOrDefault(p.getId(), List.of())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ProductResponse getProduct(Long id, Long ownerId) {
        Product product = productRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new ProductNotFoundException(id));
        Inventory inventory = inventoryRepository.findById(id).orElse(null);
        return toResponse(product, inventory, listingsByProduct(List.of(id)).getOrDefault(id, List.of()));
    }

    @Transactional
    public ProductResponse updateStock(Long id, Long ownerId, Integer onHand) {
        Product product = productRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new ProductNotFoundException(id));
        if (inventoryRepository.setOnHand(id, onHand) == 0) {
            Inventory current = inventoryRepository.findById(id).orElseThrow(() -> new ProductNotFoundException(id));
            throw new StockBelowReservedException(id, onHand, current.getReserved());
        }
        channelSync.markDirty(List.of(id));
        return toResponse(product, inventoryRepository.findById(id).orElseThrow(),
                listingsByProduct(List.of(id)).getOrDefault(id, List.of()));
    }

    /** A new SKU is pushed to every channel, since the listing there is found by SKU. */
    @Transactional
    public ProductResponse updateProduct(Long id, Long ownerId, ProductUpdateRequest request) {
        Product product = productRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new ProductNotFoundException(id));
        boolean skuChanged = request.sku() != null && !request.sku().equals(product.getSku());
        if (request.name() != null) {
            product.setName(request.name());
        }
        if (skuChanged) {
            product.setSku(request.sku());
        }
        try {
            productRepository.saveAndFlush(product);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateSkuException(request.sku());
        }
        if (skuChanged) {
            channelSync.markDirty(List.of(id));
        }
        return toResponse(product, inventoryRepository.findById(id).orElse(null),
                listingsByProduct(List.of(id)).getOrDefault(id, List.of()));
    }

    /** Removes the product with its stock and listings, unless open orders still hold some of it. */
    @Transactional
    public void deleteProduct(Long id, Long ownerId) {
        Product product = productRepository.findByIdAndOwnerId(id, ownerId)
                .orElseThrow(() -> new ProductNotFoundException(id));
        if (inventoryRepository.deleteIfUnreserved(id) == 0) {
            throw new ProductHasOpenOrdersException(product.getSku());
        }
        channelSync.removeProduct(id);
        productRepository.detachFromOrders(id);
        productRepository.deleteById(id);
    }

    private Map<Long, List<ProductResponse.ListingStatus>> listingsByProduct(List<Long> productIds) {
        return channelSync.listings(productIds).stream()
                .collect(Collectors.groupingBy(
                        l -> l.productId(),
                        Collectors.mapping(
                                l -> new ProductResponse.ListingStatus(l.channel().name(), l.status(), l.syncedQuantity(), l.syncedAt(), l.lastError()),
                                Collectors.toList())));
    }

    private ProductResponse toResponse(Product product, Inventory inventory, List<ProductResponse.ListingStatus> listings) {
        Integer onHand = inventory != null ? inventory.getOnHand() : 0;
        Integer reserved = inventory != null ? inventory.getReserved() : 0;
        return new ProductResponse(
                product.getId(),
                product.getSku(),
                product.getName(),
                onHand,
                reserved,
                onHand - reserved,
                listings
        );
    }
}
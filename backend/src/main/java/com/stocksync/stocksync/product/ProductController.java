package com.stocksync.stocksync.product;

import java.util.List;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/products")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ProductResponse createProduct(@AuthenticationPrincipal Jwt jwt,
                                         @Valid @RequestBody ProductRequest request) {
        return productService.createProduct(request, ownerId(jwt));
    }

    @GetMapping
    public List<ProductResponse> listProducts(@AuthenticationPrincipal Jwt jwt) {
        return productService.listProducts(ownerId(jwt));
    }

    @GetMapping("/{id}")
    public ProductResponse getProduct(@AuthenticationPrincipal Jwt jwt,
                                      @PathVariable Long id) {
        return productService.getProduct(id, ownerId(jwt));
    }

    @PutMapping("/{id}/stock")
    public ProductResponse updateStock(@AuthenticationPrincipal Jwt jwt,
                                       @PathVariable Long id,
                                       @Valid @RequestBody ProductStockRequest request) {
        return productService.updateStock(id, ownerId(jwt), request.onHand());
    }

    @PatchMapping("/{id}")
    public ProductResponse updateProduct(@AuthenticationPrincipal Jwt jwt,
                                         @PathVariable Long id,
                                         @Valid @RequestBody ProductUpdateRequest request) {
        return productService.updateProduct(id, ownerId(jwt), request);
    }

    /** 409 while open orders hold some of its stock. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteProduct(@AuthenticationPrincipal Jwt jwt, @PathVariable Long id) {
        productService.deleteProduct(id, ownerId(jwt));
    }

    private Long ownerId(Jwt jwt) {
        return Long.valueOf(jwt.getSubject());
    }
}
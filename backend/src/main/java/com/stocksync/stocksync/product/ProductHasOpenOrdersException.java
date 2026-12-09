package com.stocksync.stocksync.product;

public class ProductHasOpenOrdersException extends RuntimeException {

    public ProductHasOpenOrdersException(Long id) {
        super("Product " + id + " has open orders; fulfill or cancel them before deleting it");
    }
}

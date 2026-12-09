package com.stocksync.stocksync.product;

public class ProductHasOpenOrdersException extends RuntimeException {

    public ProductHasOpenOrdersException(String sku) {
        super(sku + " has open orders; fulfill or cancel them before deleting it");
    }
}

package com.stocksync.stocksync.product;

public class StockBelowReservedException extends RuntimeException {

    public StockBelowReservedException(Long productId, Integer onHand, Integer reserved) {
        super("Cannot set onHand=" + onHand + " below reserved=" + reserved + " for product " + productId);
    }
}
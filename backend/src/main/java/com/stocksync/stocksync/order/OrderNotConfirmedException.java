package com.stocksync.stocksync.order;

public class OrderNotConfirmedException extends RuntimeException {

    public OrderNotConfirmedException(Long id, OrderStatus status) {
        super("Order " + id + " is " + status + ", only CONFIRMED orders can change");
    }
}

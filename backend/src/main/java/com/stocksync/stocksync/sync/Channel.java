package com.stocksync.stocksync.sync;

/**
 * Sales channels a seller can connect. Amazon and eBay are simulated by {@link MockChannelClient};
 * Shopify is real for the account that owns the configured {@link com.stocksync.stocksync.shopify.ShopifyStore}.
 */
public enum Channel {
    SHOPIFY,
    AMAZON,
    EBAY
}

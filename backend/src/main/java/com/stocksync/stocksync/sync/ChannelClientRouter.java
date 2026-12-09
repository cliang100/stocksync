package com.stocksync.stocksync.sync;

import com.stocksync.stocksync.shopify.ShopifyStore;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/** Sends the Shopify store owner's pushes to the real store, and everything else to the simulator. */
@Primary
@Component
public class ChannelClientRouter implements ChannelClient {

    private final ShopifyStore shopify;
    private final MockChannelClient simulated;

    public ChannelClientRouter(ShopifyStore shopify, MockChannelClient simulated) {
        this.shopify = shopify;
        this.simulated = simulated;
    }

    @Override
    public void pushStock(long ownerId, Channel channel, String sku, int quantity, long seq) {
        if (channel == Channel.SHOPIFY && shopify.isOwnedBy(ownerId)) {
            shopify.client().pushStock(ownerId, channel, sku, quantity, seq);
        } else {
            simulated.pushStock(ownerId, channel, sku, quantity, seq);
        }
    }
}

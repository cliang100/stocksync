package com.stocksync.stocksync.shopify;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.stocksync.stocksync.user.User;
import com.stocksync.stocksync.user.UserRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import tools.jackson.databind.ObjectMapper;

/**
 * The one real Shopify store this deployment is connected to, if any. Every other account's
 * Shopify channel stays simulated: demo accounts are free to create, and none of them may write
 * to a real store or receive its orders.
 */
@Component
public class ShopifyStore {

    private static final Pattern SHOP_DOMAIN = Pattern.compile("[a-z0-9][a-z0-9-]*\\.myshopify\\.com");

    private final String apiSecret;
    private final String ownerEmail;
    private final ShopifyChannelClient client;
    private final UserRepository users;
    private volatile Long ownerId;

    public ShopifyStore(@Value("${stocksync.shopify.shop}") String shop,
                        @Value("${stocksync.shopify.client-id}") String clientId,
                        @Value("${stocksync.shopify.api-secret}") String apiSecret,
                        @Value("${stocksync.shopify.owner-email}") String ownerEmail,
                        @Value("${stocksync.shopify.api-version}") String apiVersion,
                        ObjectMapper json,
                        UserRepository users) {
        this.users = users;
        this.apiSecret = apiSecret;
        this.ownerEmail = ownerEmail.trim().toLowerCase(Locale.ROOT);
        Map<String, String> settings = new LinkedHashMap<>();
        settings.put("SHOPIFY_SHOP", shop);
        settings.put("SHOPIFY_CLIENT_ID", clientId);
        settings.put("SHOPIFY_API_SECRET", apiSecret);
        settings.put("SHOPIFY_OWNER_EMAIL", ownerEmail);
        List<String> missing = settings.entrySet().stream()
                .filter(setting -> setting.getValue().isBlank())
                .map(Map.Entry::getKey)
                .toList();
        if (missing.size() == settings.size()) {
            client = null;
            return;
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("Shopify is partly configured; also set " + String.join(", ", missing));
        }
        // The app credentials are sent to this host, so it must be a Shopify store and nothing else.
        if (!SHOP_DOMAIN.matcher(shop).matches()) {
            throw new IllegalStateException("SHOPIFY_SHOP must look like your-store.myshopify.com");
        }
        client = new ShopifyChannelClient(shop, apiVersion, clientId, apiSecret, json);
    }

    public boolean isConfigured() {
        return client != null;
    }

    public ShopifyChannelClient client() {
        return client;
    }

    public String apiSecret() {
        return apiSecret;
    }

    /** The account the store belongs to, once someone has signed up with SHOPIFY_OWNER_EMAIL. */
    public Optional<Long> ownerId() {
        if (client == null) {
            return Optional.empty();
        }
        Long id = ownerId;
        if (id == null) {
            id = users.findByEmail(ownerEmail).map(User::getId).orElse(null);
            ownerId = id;
        }
        return Optional.ofNullable(id);
    }

    public boolean isOwnedBy(long ownerId) {
        return ownerId().map(id -> id == ownerId).orElse(false);
    }
}

package com.stocksync.stocksync.shopify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.stocksync.stocksync.sync.Channel;
import com.stocksync.stocksync.sync.ChannelClientRouter;
import com.stocksync.stocksync.sync.MockChannelClient;
import com.stocksync.stocksync.user.User;
import com.stocksync.stocksync.user.UserRepository;

import tools.jackson.databind.json.JsonMapper;

class ShopifyStoreTests {

    private final UserRepository users = mock(UserRepository.class);

    private ShopifyStore store(String shop, String clientId, String secret, String ownerEmail) {
        return new ShopifyStore(shop, clientId, secret, ownerEmail, "2026-10", JsonMapper.builder().build(), users);
    }

    @Test
    void withoutCredentialsShopifyStaysSimulated() {
        ShopifyStore store = store("", "", "", "");

        assertThat(store.isConfigured()).isFalse();
        assertThat(store.ownerId()).isEmpty();
        verify(users, never()).findByEmail(anyString());
    }

    @Test
    void partialCredentialsStopTheAppFromStarting() {
        assertThatThrownBy(() -> store("demo.myshopify.com", "client-id", "", ""))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("Shopify is partly configured; also set SHOPIFY_API_SECRET, SHOPIFY_OWNER_EMAIL");
    }

    @Test
    void theTokenIsOnlySentToAShopifyDomain() {
        assertThatThrownBy(() -> store("evil.example.com", "client-id", "secret", "me@example.com"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("myshopify.com");
    }

    @Test
    void findsTheOwnerByEmailOnceTheyHaveSignedUp() {
        ShopifyStore store = store("demo.myshopify.com", "client-id", "secret", " Me@Example.com ");
        when(users.findByEmail("me@example.com")).thenReturn(Optional.empty());
        assertThat(store.isOwnedBy(7)).isFalse();

        User owner = new User();
        owner.setId(7L);
        when(users.findByEmail("me@example.com")).thenReturn(Optional.of(owner));
        assertThat(store.isOwnedBy(7)).isTrue();
        assertThat(store.isOwnedBy(8)).isFalse();
    }

    @Test
    void onlyTheOwnersShopifyPushesReachTheRealStore() {
        ShopifyStore store = mock(ShopifyStore.class);
        ShopifyChannelClient real = mock(ShopifyChannelClient.class);
        MockChannelClient simulated = mock(MockChannelClient.class);
        when(store.client()).thenReturn(real);
        when(store.isOwnedBy(7)).thenReturn(true);
        ChannelClientRouter router = new ChannelClientRouter(store, simulated);

        router.pushStock(7, Channel.SHOPIFY, "A", 1, 1);
        router.pushStock(7, Channel.AMAZON, "A", 1, 1);
        router.pushStock(8, Channel.SHOPIFY, "A", 1, 1);

        verify(real).pushStock(7, Channel.SHOPIFY, "A", 1, 1);
        verifyNoMoreInteractions(real);
        verify(simulated).pushStock(7, Channel.AMAZON, "A", 1, 1);
        verify(simulated).pushStock(8, Channel.SHOPIFY, "A", 1, 1);
    }
}

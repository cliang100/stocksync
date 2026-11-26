package com.stocksync.stocksync.sync;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/channels")
public class ChannelController {

    private final ChannelSyncService service;

    public ChannelController(ChannelSyncService service) {
        this.service = service;
    }

    @GetMapping
    public List<ChannelSyncService.ChannelSummary> list(@AuthenticationPrincipal Jwt jwt) {
        return service.summaries(ownerId(jwt));
    }

    /** Connecting lists every product on the channel; the worker pushes their stock. */
    @PutMapping("/{channel}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void connect(@AuthenticationPrincipal Jwt jwt, @PathVariable Channel channel) {
        service.connect(ownerId(jwt), channel);
    }

    @DeleteMapping("/{channel}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disconnect(@AuthenticationPrincipal Jwt jwt, @PathVariable Channel channel) {
        service.disconnect(ownerId(jwt), channel);
    }

    @PostMapping("/{channel}/retry")
    public Map<String, Integer> retryFailed(@AuthenticationPrincipal Jwt jwt, @PathVariable Channel channel) {
        return Map.of("retried", service.retryFailed(ownerId(jwt), channel));
    }

    private long ownerId(Jwt jwt) {
        return Long.parseLong(jwt.getSubject());
    }
}

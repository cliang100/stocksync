package com.stocksync.stocksync.sync;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ChannelSyncService {

    public record ChannelSummary(Channel channel, boolean connected, int synced, int pending, int failed) {
    }

    private final ChannelSyncRepository repository;

    public ChannelSyncService(ChannelSyncRepository repository) {
        this.repository = repository;
    }

    @Transactional(readOnly = true)
    public List<ChannelSummary> summaries(long ownerId) {
        Map<Channel, ChannelSyncRepository.Counts> counts = repository.counts(ownerId).stream()
                .collect(Collectors.toMap(ChannelSyncRepository.Counts::channel, Function.identity()));
        return Arrays.stream(Channel.values())
                .map(channel -> {
                    var c = counts.get(channel);
                    return c == null
                            ? new ChannelSummary(channel, false, 0, 0, 0)
                            : new ChannelSummary(channel, true, c.synced(), c.pending(), c.failed());
                })
                .toList();
    }

    @Transactional
    public void connect(long ownerId, Channel channel) {
        repository.connect(ownerId, channel);
    }

    @Transactional
    public void disconnect(long ownerId, Channel channel) {
        repository.disconnect(ownerId, channel);
    }

    @Transactional
    public int retryFailed(long ownerId, Channel channel) {
        return repository.retryFailed(ownerId, channel);
    }
}

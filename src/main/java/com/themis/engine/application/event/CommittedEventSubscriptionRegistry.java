package com.themis.engine.application.event;

import com.themis.engine.domain.ResourceConflictException;
import com.themis.engine.domain.event.AuditEventRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Thread-safe bounded subscriber registry receiving committed {@link AuditEventRecord}
 * projections after transaction commit for real-time delivery (e.g. SSE).
 */
@Component
public class CommittedEventSubscriptionRegistry {

    private static final Logger log = LoggerFactory.getLogger(CommittedEventSubscriptionRegistry.class);

    private final int maxSubscribers;
    private final Map<String, Subscription> subscribers = new ConcurrentHashMap<>();

    public CommittedEventSubscriptionRegistry() {
        this(256);
    }

    @Autowired
    public CommittedEventSubscriptionRegistry(@Value("${themis.events.max-subscribers:256}") int maxSubscribers) {
        if (maxSubscribers < 1) {
            throw new IllegalArgumentException("Max subscribers must be at least 1");
        }
        this.maxSubscribers = maxSubscribers;
    }

    public Runnable subscribe(
        String encounterIdFilter,
        String characterIdFilter,
        Consumer<AuditEventRecord> consumer,
        Runnable onCloseHook
    ) {
        Objects.requireNonNull(consumer, "Subscriber consumer cannot be null");
        String normalizedEncounterId = normalizeFilter(encounterIdFilter);
        String normalizedCharacterId = normalizeFilter(characterIdFilter);

        if (subscribers.size() >= maxSubscribers) {
            throw new ResourceConflictException("Maximum concurrent event stream subscribers reached");
        }

        String id = UUID.randomUUID().toString();
        Subscription sub = new Subscription(normalizedEncounterId, normalizedCharacterId, consumer, onCloseHook);
        subscribers.put(id, sub);
        return () -> subscribers.remove(id);
    }

    public void publishCommitted(AuditEventRecord record) {
        if (record == null || subscribers.isEmpty()) {
            return;
        }
        for (Map.Entry<String, Subscription> entry : subscribers.entrySet()) {
            Subscription sub = entry.getValue();
            if (!sub.matches(record)) {
                continue;
            }
            try {
                sub.consumer().accept(record);
            } catch (Exception ex) {
                log.debug("Removing failing event subscriber {}: {}", entry.getKey(), ex.getMessage());
                subscribers.remove(entry.getKey());
            }
        }
    }

    public void closeAll() {
        for (Map.Entry<String, Subscription> entry : subscribers.entrySet()) {
            Subscription removed = subscribers.remove(entry.getKey());
            if (removed != null && removed.onCloseHook() != null) {
                try {
                    removed.onCloseHook().run();
                } catch (Exception ex) {
                    log.debug("Ignoring error closing event subscriber {}: {}", entry.getKey(), ex.getMessage());
                }
            }
        }
    }

    public int activeSubscriberCount() {
        return subscribers.size();
    }

    private static String normalizeFilter(String value) {
        return (value == null || value.isBlank()) ? null : value.trim();
    }

    private record Subscription(
        String encounterIdFilter,
        String characterIdFilter,
        Consumer<AuditEventRecord> consumer,
        Runnable onCloseHook
    ) {
        boolean matches(AuditEventRecord record) {
            if (encounterIdFilter != null && !encounterIdFilter.equals(record.encounterId())) {
                return false;
            }
            if (characterIdFilter != null) {
                return characterIdFilter.equals(record.characterId())
                    || characterIdFilter.equals(record.targetCharacterId());
            }
            return true;
        }
    }
}

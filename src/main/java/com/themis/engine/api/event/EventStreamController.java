package com.themis.engine.api.event;

import com.themis.engine.api.event.response.AuditEventResponse;
import com.themis.engine.application.event.CommittedEventSubscriptionRegistry;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Server-Sent Events (SSE) controller streaming committed domain events after transaction commit.
 */
@RestController
@RequestMapping({"/api/v1/events", "/api/events"})
@Validated
public class EventStreamController {

    private final CommittedEventSubscriptionRegistry subscriptionRegistry;
    private final AuditEventApiMapper auditEventApiMapper;
    private final long sseTimeoutMs;

    public EventStreamController(
        CommittedEventSubscriptionRegistry subscriptionRegistry,
        AuditEventApiMapper auditEventApiMapper,
        @Value("${themis.events.sse-timeout-ms:300000}") long sseTimeoutMs
    ) {
        this.subscriptionRegistry = subscriptionRegistry;
        this.auditEventApiMapper = auditEventApiMapper;
        this.sseTimeoutMs = sseTimeoutMs;
    }

    @GetMapping(value = "/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamEvents(
        @RequestParam(required = false) @Size(max = 255, message = "Encounter ID filter must not exceed 255 characters") String encounterId,
        @RequestParam(required = false) @Size(max = 255, message = "Character ID filter must not exceed 255 characters") String characterId
    ) {
        return openStream(subscriptionRegistry, auditEventApiMapper, sseTimeoutMs, encounterId, characterId);
    }

    public static SseEmitter openStream(
        CommittedEventSubscriptionRegistry registry,
        AuditEventApiMapper mapper,
        long timeoutMs,
        String encounterIdFilter,
        String characterIdFilter
    ) {
        SseEmitter emitter = new SseEmitter(timeoutMs);
        AtomicReference<Runnable> unsubscribeRef = new AtomicReference<>();
        Runnable cleanup = () -> {
            Runnable unsubscribe = unsubscribeRef.getAndSet(null);
            if (unsubscribe != null) {
                unsubscribe.run();
            }
        };

        Runnable unsubscribe = registry.subscribe(
            encounterIdFilter,
            characterIdFilter,
            record -> {
                try {
                    AuditEventResponse payload = mapper.toResponse(record);
                    emitter.send(
                        SseEmitter.event()
                            .id(payload.eventId())
                            .name(payload.eventType().name())
                            .data(payload)
                    );
                } catch (IOException | IllegalStateException ex) {
                    cleanup.run();
                    emitter.completeWithError(ex);
                }
            },
            emitter::complete
        );
        unsubscribeRef.set(unsubscribe);

        emitter.onCompletion(cleanup);
        emitter.onTimeout(() -> {
            cleanup.run();
            emitter.complete();
        });
        emitter.onError(ex -> cleanup.run());

        try {
            emitter.send(SseEmitter.event().name("connected").data(Map.of("status", "connected")));
        } catch (IOException ex) {
            cleanup.run();
            emitter.completeWithError(ex);
        }

        return emitter;
    }
}

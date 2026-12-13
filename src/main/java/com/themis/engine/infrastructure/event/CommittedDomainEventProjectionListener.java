package com.themis.engine.infrastructure.event;

import com.themis.engine.application.event.CommittedEventSubscriptionRegistry;
import com.themis.engine.domain.event.AuditEventRecord;
import com.themis.engine.domain.event.DomainEvent;
import com.themis.engine.domain.event.DomainEventStore;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Projects committed {@link DomainEvent}s strictly after the enclosing transaction commits
 * into the append-only {@link DomainEventStore} (inside a {@code REQUIRES_NEW} transaction)
 * and then fans them out to live subscribers via {@link CommittedEventSubscriptionRegistry}.
 */
@Component
public class CommittedDomainEventProjectionListener {

    public static final String METRIC_EVENTS_PUBLISHED = "themis.events.published.count";
    public static final String METRIC_EVENTS_AUDIT_ERRORS = "themis.events.audit.error.count";

    private static final Logger log = LoggerFactory.getLogger(CommittedDomainEventProjectionListener.class);

    private final DomainEventStore domainEventStore;
    private final CommittedEventSubscriptionRegistry subscriptionRegistry;
    private final TransactionTemplate requiresNewTx;
    private final MeterRegistry meterRegistry;

    @Autowired
    public CommittedDomainEventProjectionListener(
        DomainEventStore domainEventStore,
        CommittedEventSubscriptionRegistry subscriptionRegistry,
        PlatformTransactionManager transactionManager,
        MeterRegistry meterRegistry
    ) {
        this.domainEventStore = domainEventStore;
        this.subscriptionRegistry = subscriptionRegistry;
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.requiresNewTx = template;
        this.meterRegistry = meterRegistry != null ? meterRegistry : new SimpleMeterRegistry();
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = false)
    public void onDomainEventCommitted(DomainEvent event) {
        AuditEventRecord record = event.toAuditRecord();
        AuditEventRecord persisted = record;

        try {
            persisted = requiresNewTx.execute(status -> domainEventStore.append(record));
            if (persisted == null) {
                persisted = record;
            }
            meterRegistry.counter(METRIC_EVENTS_PUBLISHED, "type", record.eventType().name()).increment();
        } catch (Exception ex) {
            meterRegistry.counter(METRIC_EVENTS_AUDIT_ERRORS, "type", record.eventType().name()).increment();
            log.warn("Failed to persist domain audit event {}: {}", record.eventId(), ex.getMessage());
        }

        subscriptionRegistry.publishCommitted(persisted);
    }
}

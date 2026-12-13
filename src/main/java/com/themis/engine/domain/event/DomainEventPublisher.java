package com.themis.engine.domain.event;

/**
 * Outbound port for publishing domain events emitted during state-changing operations.
 */
public interface DomainEventPublisher {

    DomainEventPublisher NO_OP = event -> {};

    void publish(DomainEvent event);
}

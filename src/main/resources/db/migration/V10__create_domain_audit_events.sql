CREATE TABLE domain_audit_events (
    id VARCHAR(64) PRIMARY KEY,
    event_type VARCHAR(64) NOT NULL,
    occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
    character_id VARCHAR(255),
    target_character_id VARCHAR(255),
    encounter_id VARCHAR(255),
    summary VARCHAR(500) NOT NULL,
    details_json TEXT NOT NULL
);

CREATE INDEX idx_domain_audit_events_encounter
    ON domain_audit_events (encounter_id, occurred_at);

CREATE INDEX idx_domain_audit_events_character
    ON domain_audit_events (character_id, occurred_at);

CREATE INDEX idx_domain_audit_events_target_character
    ON domain_audit_events (target_character_id, occurred_at);

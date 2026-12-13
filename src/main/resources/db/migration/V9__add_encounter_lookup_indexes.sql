CREATE INDEX idx_encounter_participants_combatant
    ON encounter_participants (combatant_id, combatant_type);

CREATE INDEX idx_encounters_status
    ON encounters (status);

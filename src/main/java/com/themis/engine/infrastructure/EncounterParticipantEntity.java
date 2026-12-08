package com.themis.engine.infrastructure;

import jakarta.persistence.*;
import java.util.Objects;

@Entity
@Table(name = "encounter_participants")
public class EncounterParticipantEntity {

    @EmbeddedId
    private EncounterParticipantId id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("encounterId")
    @JoinColumn(name = "encounter_id", nullable = false)
    private EncounterEntity encounter;

    @Column(name = "combatant_type", nullable = false)
    private String combatantType;

    @Column(nullable = false)
    private String name;

    @Column(name = "initiative_roll")
    private Integer initiativeRoll;

    @Column(name = "initiative_total")
    private Integer initiativeTotal;

    @Column(name = "dexterity_modifier", nullable = false)
    private int dexterityModifier;

    @Column(name = "sort_order", nullable = false)
    private int sortOrder;

    public EncounterParticipantEntity() {}

    public EncounterParticipantEntity(
        EncounterEntity encounter,
        String combatantId,
        String combatantType,
        String name,
        Integer initiativeRoll,
        Integer initiativeTotal,
        int dexterityModifier,
        int sortOrder
    ) {
        this.id = new EncounterParticipantId(encounter != null ? encounter.getId() : null, combatantId);
        this.encounter = encounter;
        this.combatantType = combatantType;
        this.name = name;
        this.initiativeRoll = initiativeRoll;
        this.initiativeTotal = initiativeTotal;
        this.dexterityModifier = dexterityModifier;
        this.sortOrder = sortOrder;
    }

    public EncounterParticipantId getId() {
        return id;
    }

    public void setId(EncounterParticipantId id) {
        this.id = id;
    }

    public EncounterEntity getEncounter() {
        return encounter;
    }

    public void setEncounter(EncounterEntity encounter) {
        this.encounter = encounter;
        if (encounter != null && this.id != null) {
            this.id.setEncounterId(encounter.getId());
        }
    }

    public String getEncounterId() {
        return id != null ? id.getEncounterId() : null;
    }

    public String getCombatantId() {
        return id != null ? id.getCombatantId() : null;
    }

    public String getCombatantType() {
        return combatantType;
    }

    public void setCombatantType(String combatantType) {
        this.combatantType = combatantType;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public Integer getInitiativeRoll() {
        return initiativeRoll;
    }

    public void setInitiativeRoll(Integer initiativeRoll) {
        this.initiativeRoll = initiativeRoll;
    }

    public Integer getInitiativeTotal() {
        return initiativeTotal;
    }

    public void setInitiativeTotal(Integer initiativeTotal) {
        this.initiativeTotal = initiativeTotal;
    }

    public int getDexterityModifier() {
        return dexterityModifier;
    }

    public void setDexterityModifier(int dexterityModifier) {
        this.dexterityModifier = dexterityModifier;
    }

    public int getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(int sortOrder) {
        this.sortOrder = sortOrder;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof EncounterParticipantEntity that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}

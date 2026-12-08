package com.themis.engine.infrastructure;

import jakarta.persistence.*;
import java.util.Objects;

@Entity
@Table(name = "character_equipped_weapons")
public class CharacterEquippedWeaponEntity {

    @EmbeddedId
    private CharacterEquippedWeaponId id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("characterId")
    @JoinColumn(name = "character_id", nullable = false)
    private CharacterEntity character;

    @Column(nullable = false)
    private String name;

    @Column(name = "modifiers_json", columnDefinition = "TEXT", nullable = false)
    private String modifiersJson;

    @Column(name = "damage_roll", nullable = false)
    private String damageRoll;

    @Column(name = "critical_threat_min", nullable = false)
    private int criticalThreatMin;

    @Column(name = "critical_multiplier", nullable = false)
    private int criticalMultiplier;

    @Column(nullable = false)
    private String type;

    public CharacterEquippedWeaponEntity() {}

    public CharacterEquippedWeaponEntity(
        CharacterEntity character,
        String weaponId,
        String name,
        String type,
        String modifiersJson,
        String damageRoll,
        int criticalThreatMin,
        int criticalMultiplier
    ) {
        this.id = new CharacterEquippedWeaponId(character != null ? character.getId() : null, weaponId);
        this.character = character;
        this.name = name;
        this.type = type;
        this.modifiersJson = modifiersJson;
        this.damageRoll = damageRoll;
        this.criticalThreatMin = criticalThreatMin;
        this.criticalMultiplier = criticalMultiplier;
    }

    public CharacterEquippedWeaponId getId() {
        return id;
    }

    public void setId(CharacterEquippedWeaponId id) {
        this.id = id;
    }

    public CharacterEntity getCharacter() {
        return character;
    }

    public void setCharacter(CharacterEntity character) {
        this.character = character;
        if (character != null && this.id != null) {
            this.id.setCharacterId(character.getId());
        }
    }

    public String getCharacterId() {
        return id != null ? id.getCharacterId() : null;
    }

    public String getWeaponId() {
        return id != null ? id.getWeaponId() : null;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public String getModifiersJson() {
        return modifiersJson;
    }

    public void setModifiersJson(String modifiersJson) {
        this.modifiersJson = modifiersJson;
    }

    public String getDamageRoll() {
        return damageRoll;
    }

    public void setDamageRoll(String damageRoll) {
        this.damageRoll = damageRoll;
    }

    public int getCriticalThreatMin() {
        return criticalThreatMin;
    }

    public void setCriticalThreatMin(int criticalThreatMin) {
        this.criticalThreatMin = criticalThreatMin;
    }

    public int getCriticalMultiplier() {
        return criticalMultiplier;
    }

    public void setCriticalMultiplier(int criticalMultiplier) {
        this.criticalMultiplier = criticalMultiplier;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CharacterEquippedWeaponEntity that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}

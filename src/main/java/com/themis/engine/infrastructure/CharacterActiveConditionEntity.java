package com.themis.engine.infrastructure;

import jakarta.persistence.*;
import java.util.Objects;

@Entity
@Table(name = "character_active_conditions")
public class CharacterActiveConditionEntity {

    @EmbeddedId
    private CharacterActiveConditionId id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("characterId")
    @JoinColumn(name = "character_id", nullable = false)
    private CharacterEntity character;

    @Column(nullable = false)
    private String name;

    @Column(name = "modifiers_json", columnDefinition = "TEXT", nullable = false)
    private String modifiersJson;

    @Column(name = "duration_rounds")
    private Integer durationRounds;

    @Column(name = "stacking_group")
    private String stackingGroup;

    public CharacterActiveConditionEntity() {}

    public CharacterActiveConditionEntity(
        CharacterEntity character,
        String conditionId,
        String name,
        String modifiersJson,
        Integer durationRounds,
        String stackingGroup
    ) {
        this.id = new CharacterActiveConditionId(character != null ? character.getId() : null, conditionId);
        this.character = character;
        this.name = name;
        this.modifiersJson = modifiersJson;
        this.durationRounds = durationRounds;
        this.stackingGroup = stackingGroup;
    }

    public CharacterActiveConditionId getId() {
        return id;
    }

    public void setId(CharacterActiveConditionId id) {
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

    public String getConditionId() {
        return id != null ? id.getConditionId() : null;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getModifiersJson() {
        return modifiersJson;
    }

    public void setModifiersJson(String modifiersJson) {
        this.modifiersJson = modifiersJson;
    }

    public Integer getDurationRounds() {
        return durationRounds;
    }

    public void setDurationRounds(Integer durationRounds) {
        this.durationRounds = durationRounds;
    }

    public String getStackingGroup() {
        return stackingGroup;
    }

    public void setStackingGroup(String stackingGroup) {
        this.stackingGroup = stackingGroup;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CharacterActiveConditionEntity that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}

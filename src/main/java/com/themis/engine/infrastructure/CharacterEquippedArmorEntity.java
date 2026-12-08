package com.themis.engine.infrastructure;

import jakarta.persistence.*;
import java.util.Objects;

@Entity
@Table(name = "character_equipped_armors")
public class CharacterEquippedArmorEntity {

    @EmbeddedId
    private CharacterEquippedArmorId id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("characterId")
    @JoinColumn(name = "character_id", nullable = false)
    private CharacterEntity character;

    @Column(nullable = false)
    private String name;

    @Column(name = "modifiers_json", columnDefinition = "TEXT", nullable = false)
    private String modifiersJson;

    @Column(name = "max_dexterity_bonus")
    private Integer maxDexterityBonus;

    public CharacterEquippedArmorEntity() {}

    public CharacterEquippedArmorEntity(
        CharacterEntity character,
        String armorId,
        String name,
        String modifiersJson,
        Integer maxDexterityBonus
    ) {
        this.id = new CharacterEquippedArmorId(character != null ? character.getId() : null, armorId);
        this.character = character;
        this.name = name;
        this.modifiersJson = modifiersJson;
        this.maxDexterityBonus = maxDexterityBonus;
    }

    public CharacterEquippedArmorId getId() {
        return id;
    }

    public void setId(CharacterEquippedArmorId id) {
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

    public String getArmorId() {
        return id != null ? id.getArmorId() : null;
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

    public Integer getMaxDexterityBonus() {
        return maxDexterityBonus;
    }

    public void setMaxDexterityBonus(Integer maxDexterityBonus) {
        this.maxDexterityBonus = maxDexterityBonus;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CharacterEquippedArmorEntity that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}

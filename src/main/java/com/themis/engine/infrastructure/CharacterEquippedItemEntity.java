package com.themis.engine.infrastructure;

import jakarta.persistence.*;
import java.util.Objects;

@Entity
@Table(name = "character_equipped_items")
public class CharacterEquippedItemEntity {

    @EmbeddedId
    private CharacterEquippedItemId id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @MapsId("characterId")
    @JoinColumn(name = "character_id", nullable = false)
    private CharacterEntity character;

    @Column(nullable = false)
    private String name;

    @Column(name = "modifiers_json", columnDefinition = "TEXT", nullable = false)
    private String modifiersJson;

    public CharacterEquippedItemEntity() {}

    public CharacterEquippedItemEntity(
        CharacterEntity character,
        String itemId,
        String name,
        String modifiersJson
    ) {
        this.id = new CharacterEquippedItemId(character != null ? character.getId() : null, itemId);
        this.character = character;
        this.name = name;
        this.modifiersJson = modifiersJson;
    }

    public CharacterEquippedItemId getId() {
        return id;
    }

    public void setId(CharacterEquippedItemId id) {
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

    public String getItemId() {
        return id != null ? id.getItemId() : null;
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

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof CharacterEquippedItemEntity that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}

package com.themis.engine.infrastructure;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class CharacterEquippedWeaponId implements Serializable {
    private static final long serialVersionUID = 1L;

    @Column(name = "character_id", nullable = false)
    private String characterId;

    @Column(name = "weapon_id", nullable = false)
    private String weaponId;

    public CharacterEquippedWeaponId() {}

    public CharacterEquippedWeaponId(String characterId, String weaponId) {
        this.characterId = characterId;
        this.weaponId = weaponId;
    }

    public String getCharacterId() {
        return characterId;
    }

    public void setCharacterId(String characterId) {
        this.characterId = characterId;
    }

    public String getWeaponId() {
        return weaponId;
    }

    public void setWeaponId(String weaponId) {
        this.weaponId = weaponId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        CharacterEquippedWeaponId that = (CharacterEquippedWeaponId) o;
        return Objects.equals(characterId, that.characterId) &&
               Objects.equals(weaponId, that.weaponId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(characterId, weaponId);
    }
}

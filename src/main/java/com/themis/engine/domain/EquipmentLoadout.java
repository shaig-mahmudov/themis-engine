package com.themis.engine.domain;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Manages equipped items, weapons, and armor for a {@link Character} and synchronizes
 * their passive/AC modifiers with the character's {@link StatBlock}.
 */
public final class EquipmentLoadout implements java.io.Serializable {
    private static final long serialVersionUID = 1L;

    private final List<EquippableItem> equippedItems = new ArrayList<>();
    private final List<Weapon> equippedWeapons = new ArrayList<>();
    private final List<Armor> equippedArmors = new ArrayList<>();

    public List<EquippableItem> getEquippedItems() {
        return List.copyOf(equippedItems);
    }

    public List<Weapon> getEquippedWeapons() {
        return List.copyOf(equippedWeapons);
    }

    public List<Armor> getEquippedArmors() {
        return List.copyOf(equippedArmors);
    }

    public Optional<Weapon> findWeaponById(String weaponId) {
        if (weaponId == null || weaponId.isBlank()) {
            return Optional.empty();
        }
        return equippedWeapons.stream().filter(w -> w.id().equals(weaponId)).findFirst();
    }

    public Integer getLowestMaxDexterityBonus() {
        return equippedArmors.stream()
            .map(Armor::maxDexterityBonus)
            .filter(Objects::nonNull)
            .reduce(Integer::min)
            .orElse(null);
    }

    public void equip(EquippableItem item, StatBlock statBlock) {
        if (item == null) {
            throw new IllegalArgumentException("Cannot equip null item");
        }
        unequipItemById(item.id(), statBlock);
        equippedItems.add(item);
        statBlock.applyModifiers(item.modifiers());
    }

    public boolean unequipItemById(String itemId, StatBlock statBlock) {
        if (itemId == null || itemId.isBlank()) {
            throw new IllegalArgumentException("Cannot unequip null or blank item ID");
        }
        EquippableItem found = equippedItems.stream()
            .filter(i -> i.id().equals(itemId))
            .findFirst()
            .orElse(null);
        if (found != null && equippedItems.remove(found)) {
            statBlock.removeModifiers(found.modifiers());
            return true;
        }
        return false;
    }

    public void equipWeapon(Weapon weapon, StatBlock statBlock) {
        if (weapon == null) {
            throw new IllegalArgumentException("Cannot equip null weapon");
        }
        unequipWeaponById(weapon.id(), statBlock);
        equippedWeapons.add(weapon);
        statBlock.applyPassiveWeaponModifiers(weapon.modifiers());
    }

    public boolean unequipWeaponById(String weaponId, StatBlock statBlock) {
        if (weaponId == null || weaponId.isBlank()) {
            throw new IllegalArgumentException("Cannot unequip null or blank weapon ID");
        }
        Weapon found = equippedWeapons.stream()
            .filter(w -> w.id().equals(weaponId))
            .findFirst()
            .orElse(null);
        if (found != null && equippedWeapons.remove(found)) {
            statBlock.removePassiveWeaponModifiers(found.modifiers());
            return true;
        }
        return false;
    }

    public void equipArmor(Armor armor, StatBlock statBlock) {
        if (armor == null) {
            throw new IllegalArgumentException("Cannot equip null armor");
        }
        unequipArmorById(armor.id(), statBlock);
        equippedArmors.add(armor);
        statBlock.applyModifiers(armor.modifiers());
    }

    public boolean unequipArmorById(String armorId, StatBlock statBlock) {
        if (armorId == null || armorId.isBlank()) {
            throw new IllegalArgumentException("Cannot unequip null or blank armor ID");
        }
        Armor found = equippedArmors.stream()
            .filter(a -> a.id().equals(armorId))
            .findFirst()
            .orElse(null);
        if (found != null && equippedArmors.remove(found)) {
            statBlock.removeModifiers(found.modifiers());
            return true;
        }
        return false;
    }
}

package com.themis.engine.api.character;

import com.themis.engine.api.character.request.ApplyConditionRequest;
import com.themis.engine.api.character.request.CreateCharacterRequest;
import com.themis.engine.api.character.request.EquipArmorRequest;
import com.themis.engine.api.character.request.EquipItemRequest;
import com.themis.engine.api.character.request.EquipWeaponRequest;
import com.themis.engine.api.character.response.CharacterResponse;
import com.themis.engine.api.character.response.StatBreakdownResponse;
import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.api.common.dto.ModifierSourceDto;
import com.themis.engine.domain.Armor;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.Condition;
import com.themis.engine.domain.DiceRoll;
import com.themis.engine.domain.EquippableItem;
import com.themis.engine.domain.Modifier;
import com.themis.engine.domain.ModifierSource;
import com.themis.engine.domain.StatBreakdown;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.Weapon;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Component responsible for mapping between Character API contracts and Domain aggregates.
 */
@Component
public class CharacterApiMapper {

    public Character toDomain(CreateCharacterRequest request) {
        Objects.requireNonNull(request, "Create character request cannot be null");
        return new Character(
            request.id(),
            request.name(),
            request.level(),
            request.baseStr(),
            request.baseDex(),
            request.baseCon(),
            request.baseInt(),
            request.baseWis(),
            request.baseCha(),
            request.baseHitPoints(),
            request.baseAttackBonus(),
            request.baseFortitude(),
            request.baseReflex(),
            request.baseWill()
        );
    }

    public EquippableItem toDomain(EquipItemRequest request) {
        Objects.requireNonNull(request, "Equip item request cannot be null");
        return new EquippableItem(
            request.id(),
            request.name(),
            toDomainModifiers(request.modifiers())
        );
    }

    public Weapon toDomain(EquipWeaponRequest request) {
        Objects.requireNonNull(request, "Equip weapon request cannot be null");
        return new Weapon(
            request.id(),
            request.name(),
            request.type(),
            toDomainModifiers(request.modifiers()),
            DiceRoll.parse(request.damageRoll()),
            request.criticalThreatMin(),
            request.criticalMultiplier()
        );
    }

    public Armor toDomain(EquipArmorRequest request) {
        Objects.requireNonNull(request, "Equip armor request cannot be null");
        return new Armor(
            request.id(),
            request.name(),
            toDomainModifiers(request.modifiers()),
            request.maxDexterityBonus()
        );
    }

    public Condition toDomain(ApplyConditionRequest request) {
        Objects.requireNonNull(request, "Apply condition request cannot be null");
        return new Condition(
            request.id(),
            request.name(),
            toDomainModifiers(request.modifiers()),
            request.durationRounds(),
            request.stackingGroup()
        );
    }

    private Map<StatType, List<Modifier>> toDomainModifiers(Map<StatType, List<ModifierDto>> dtoMap) {
        if (dtoMap == null || dtoMap.isEmpty()) {
            return Map.of();
        }
        Map<StatType, List<Modifier>> result = new LinkedHashMap<>();
        for (Map.Entry<StatType, List<ModifierDto>> entry : dtoMap.entrySet()) {
            if (entry.getKey() == null) {
                throw new IllegalArgumentException("Modifier stat type cannot be null");
            }
            if (entry.getValue() == null) {
                throw new IllegalArgumentException("Modifier list cannot be null");
            }
            List<Modifier> converted = entry.getValue().stream()
                .map(this::toDomainModifier)
                .toList();
            result.put(entry.getKey(), converted);
        }
        return result;
    }

    private Modifier toDomainModifier(ModifierDto dto) {
        if (dto == null) {
            throw new IllegalArgumentException("Modifier entry cannot be null");
        }
        if (dto.source() == null) {
            throw new IllegalArgumentException("Modifier source cannot be null");
        }
        ModifierSource source = new ModifierSource(
            dto.source().id(),
            dto.source().name(),
            dto.source().type()
        );
        return new Modifier(dto.value(), dto.type(), source);
    }

    private Map<StatType, List<ModifierDto>> toDtoModifiers(Map<StatType, List<Modifier>> domainMap) {
        if (domainMap == null || domainMap.isEmpty()) {
            return Map.of();
        }
        Map<StatType, List<ModifierDto>> result = new LinkedHashMap<>();
        for (Map.Entry<StatType, List<Modifier>> entry : domainMap.entrySet()) {
            List<ModifierDto> converted = entry.getValue().stream()
                .map(mod -> new ModifierDto(
                    mod.value(),
                    mod.type(),
                    new ModifierSourceDto(mod.source().id(), mod.source().name(), mod.source().type())
                ))
                .toList();
            result.put(entry.getKey(), converted);
        }
        return result;
    }

    public CharacterResponse toResponse(Character c) {
        Objects.requireNonNull(c, "Character cannot be null");

        Map<String, CharacterResponse.AttributeDto> attributesMap = Map.of(
            "STRENGTH", new CharacterResponse.AttributeDto(c.getAttributeScore(StatType.STRENGTH), c.getAttributeModifier(StatType.STRENGTH)),
            "DEXTERITY", new CharacterResponse.AttributeDto(c.getAttributeScore(StatType.DEXTERITY), c.getAttributeModifier(StatType.DEXTERITY)),
            "CONSTITUTION", new CharacterResponse.AttributeDto(c.getAttributeScore(StatType.CONSTITUTION), c.getAttributeModifier(StatType.CONSTITUTION)),
            "INTELLIGENCE", new CharacterResponse.AttributeDto(c.getAttributeScore(StatType.INTELLIGENCE), c.getAttributeModifier(StatType.INTELLIGENCE)),
            "WISDOM", new CharacterResponse.AttributeDto(c.getAttributeScore(StatType.WISDOM), c.getAttributeModifier(StatType.WISDOM)),
            "CHARISMA", new CharacterResponse.AttributeDto(c.getAttributeScore(StatType.CHARISMA), c.getAttributeModifier(StatType.CHARISMA))
        );

        List<CharacterResponse.EquippedItemDto> items = c.getEquippedItems().stream()
            .map(item -> new CharacterResponse.EquippedItemDto(item.id(), item.name(), toDtoModifiers(item.modifiers())))
            .toList();

        List<CharacterResponse.EquippedWeaponDto> weapons = c.getEquippedWeapons().stream()
            .map(w -> new CharacterResponse.EquippedWeaponDto(
                w.id(),
                w.name(),
                w.type(),
                toDtoModifiers(w.modifiers()),
                w.damageRoll().toString(),
                w.criticalThreatMin(),
                w.criticalMultiplier()
            ))
            .toList();

        List<CharacterResponse.EquippedArmorDto> armors = c.getEquippedArmors().stream()
            .map(a -> new CharacterResponse.EquippedArmorDto(
                a.id(),
                a.name(),
                toDtoModifiers(a.modifiers()),
                a.maxDexterityBonus()
            ))
            .toList();

        List<CharacterResponse.ActiveConditionDto> conditions = c.getActiveConditions().stream()
            .map(cond -> new CharacterResponse.ActiveConditionDto(
                cond.id(),
                cond.name(),
                toDtoModifiers(cond.modifiers()),
                cond.durationRounds(),
                cond.stackingGroup()
            ))
            .toList();

        CharacterResponse.SpellcastingDto spellcastingDto = null;
        if (c.getSpellcastingFeature() != null) {
            var sf = c.getSpellcastingFeature();
            int[] maxSlots = new int[10];
            int[] remainingSlots = new int[10];
            int[] spellSaveDcs = new int[10];
            for (int i = 0; i <= 9; i++) {
                maxSlots[i] = sf.getMaxSlots(i);
                remainingSlots[i] = sf.getRemainingSlots(i);
                spellSaveDcs[i] = c.getSpellSaveDC(i);
            }
            spellcastingDto = new CharacterResponse.SpellcastingDto(sf.getCasterLevel(), sf.getCastingAttribute().name(), maxSlots, remainingSlots, spellSaveDcs);
        }

        CharacterResponse.TurnStateDto turnStateDto = new CharacterResponse.TurnStateDto(
            c.getTurnState().isStandardUsed(),
            c.getTurnState().isMoveUsed(),
            c.getTurnState().isSwiftUsed()
        );

        return new CharacterResponse(
            c.getId(),
            c.getName(),
            c.getLevel(),
            c.getVersion(),
            attributesMap,
            c.getArmorClass(),
            c.getBaseAttackBonus(),
            c.getMaxHitPoints(),
            c.getCurrentHitPoints(),
            c.getCurrentDamage(),
            c.getSave(StatType.FORTITUDE),
            c.getSave(StatType.REFLEX),
            c.getSave(StatType.WILL),
            items,
            weapons,
            armors,
            conditions,
            spellcastingDto,
            turnStateDto,
            c.isConscious(),
            c.isDead()
        );
    }

    public StatBreakdownResponse toStatBreakdownResponse(StatBreakdown breakdown) {
        Objects.requireNonNull(breakdown, "StatBreakdown cannot be null");
        List<StatBreakdownResponse.StatComponentDto> components = breakdown.components().stream()
            .map(comp -> new StatBreakdownResponse.StatComponentDto(comp.label(), comp.value()))
            .toList();
        List<ModifierDto> applied = breakdown.appliedModifiers().stream()
            .map(this::toDtoModifier)
            .toList();
        List<StatBreakdownResponse.SuppressedModifierDto> suppressed = breakdown.suppressedModifiers().stream()
            .map(sup -> new StatBreakdownResponse.SuppressedModifierDto(
                toDtoModifier(sup.modifier()),
                sup.reason(),
                sup.explanation()
            ))
            .toList();
        return new StatBreakdownResponse(
            breakdown.statType(),
            breakdown.weaponId(),
            breakdown.baseValue(),
            components,
            applied,
            suppressed,
            breakdown.armorMaxDexBonus(),
            breakdown.armorDexCapApplied(),
            breakdown.finalValue(),
            breakdown.notes()
        );
    }

    public Map<StatType, StatBreakdownResponse> toStatBreakdownResponseMap(Map<StatType, StatBreakdown> breakdowns) {
        Objects.requireNonNull(breakdowns, "StatBreakdown map cannot be null");
        Map<StatType, StatBreakdownResponse> mapped = new java.util.EnumMap<>(StatType.class);
        for (Map.Entry<StatType, StatBreakdown> entry : breakdowns.entrySet()) {
            mapped.put(entry.getKey(), toStatBreakdownResponse(entry.getValue()));
        }
        return mapped;
    }

    private ModifierDto toDtoModifier(Modifier mod) {
        return new ModifierDto(
            mod.value(),
            mod.type(),
            new ModifierSourceDto(mod.source().id(), mod.source().name(), mod.source().type())
        );
    }
}

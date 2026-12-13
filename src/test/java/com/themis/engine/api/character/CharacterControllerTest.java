package com.themis.engine.api.character;

import com.themis.engine.IntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.api.character.request.ApplyConditionRequest;
import com.themis.engine.api.character.request.ConfigureSpellcastingRequest;
import com.themis.engine.api.character.request.CreateCharacterRequest;
import com.themis.engine.api.character.request.EquipArmorRequest;
import com.themis.engine.api.character.request.EquipItemRequest;
import com.themis.engine.api.character.request.EquipWeaponRequest;
import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.api.common.dto.ModifierSourceDto;
import com.themis.engine.domain.ModifierType;
import com.themis.engine.domain.SourceType;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.WeaponType;
import com.themis.engine.infrastructure.security.IdempotencyFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
@Transactional
class CharacterControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void testCreateCharacterAndGet() throws Exception {
        CreateCharacterRequest request = new CreateCharacterRequest(
            "test-char-1",
            "Valeros",
            3,
            16, 12, 14, 10, 10, 10,
            24, 3, 3, 1, 1
        );

        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").value("test-char-1"))
                .andExpect(jsonPath("$.name").value("Valeros"))
                .andExpect(jsonPath("$.level").value(3))
                .andExpect(jsonPath("$.maxHitPoints").value(30)) // 24 + (CON mod 2 * lvl 3) = 30
                .andExpect(jsonPath("$.currentHitPoints").value(30));

        mockMvc.perform(get("/api/characters/test-char-1")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Valeros"))
                .andExpect(jsonPath("$.attributes.STRENGTH.score").value(16))
                .andExpect(jsonPath("$.attributes.STRENGTH.modifier").value(3));
    }

    @Test
    void testEquipItemAndCondition() throws Exception {
        // 1. Create character
        CreateCharacterRequest request = new CreateCharacterRequest(
            "test-char-2",
            "Kyra",
            2,
            12, 10, 12, 10, 16, 14,
            16, 1, 3, 0, 3
        );
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        // 2. Equip item
        EquipItemRequest ring = new EquipItemRequest(
            "ring-protection-1",
            "Ring of Protection +1",
            Map.of(StatType.ARMOR_CLASS, List.of(new ModifierDto(1, ModifierType.DEFLECTION, new ModifierSourceDto("ring", "Ring", SourceType.ITEM))))
        );
        mockMvc.perform(post("/api/characters/test-char-2/equip-item")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(ring)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.armorClass").value(11)); // Base 10 + Dex 0 + Ring 1 = 11

        // 3. Apply condition
        ApplyConditionRequest shaken = new ApplyConditionRequest(
            "shaken-cond",
            "Shaken",
            Map.of(StatType.WILL, List.of(new ModifierDto(-2, ModifierType.UNTYPED, new ModifierSourceDto("fear", "Fear", SourceType.CONDITION)))),
            null,
            null
        );
        mockMvc.perform(post("/api/characters/test-char-2/apply-condition")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(shaken)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.willSave").value(4)); // Base 3 + Wis 3 - Shaken 2 = 4
    }

    @Test
    void testCreateCharacter_ValidationFailed() throws Exception {
        // Blank name and invalid level
        CreateCharacterRequest request = new CreateCharacterRequest(
            "test-char-3",
            "",
            0,
            16, 12, 14, 10, 10, 10,
            24, 3, 3, 1, 1
        );

        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.message").value("Input validation failed for request body"))
                .andExpect(jsonPath("$.fieldErrors.name").value("Character Name cannot be blank"))
                .andExpect(jsonPath("$.fieldErrors.level").value("Character Level must be at least 1"))
                .andExpect(jsonPath("$.details").isNotEmpty());
    }

    @Test
    void testCreateCharacter_MalformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\": \"c1\", \"level\": \"not-a-number\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Malformed Request Body"));
    }

    @Test
    void testConfigureSpellcasting_NegativeSlotCountRejectedAtBoundary() throws Exception {
        ConfigureSpellcastingRequest request = new ConfigureSpellcastingRequest(
            1, "INTELLIGENCE", Arrays.asList(3, -1, 0, 0, 0, 0, 0, 0, 0, 0)
        );

        mockMvc.perform(post("/api/characters/test-wizard/spellcasting")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors['maxSlots[1]']").value("Slot count cannot be negative"));
    }

    @Test
    void testApplyCondition_NonPositiveDurationRejectedAtBoundary() throws Exception {
        ApplyConditionRequest request = new ApplyConditionRequest(
            "cond-1", "Shaken", Map.of(), 0, null
        );

        mockMvc.perform(post("/api/characters/test-char-2/apply-condition")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors.durationRounds").value("Duration rounds must be at least 1"));
    }

    @Test
    void testEquipWeapon_InvalidDiceNotationRejectedAtBoundary() throws Exception {
        EquipWeaponRequest request = new EquipWeaponRequest(
            "bad-dice", "Broken Sword", WeaponType.MELEE, Map.of(), "invalid-dice", 19, 2
        );

        mockMvc.perform(post("/api/characters/test-char-2/equip-weapon")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors.damageRoll").exists());
    }

    @Test
    void testUnequipItem_BlankItemIdRejectedAtBoundary() throws Exception {
        mockMvc.perform(post("/api/characters/test-char-2/unequip-item?itemId= ")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testEquipWeapon_ValidationFailed() throws Exception {
        // Invalid critical multiplier (<2) and invalid threat min (<15)
        EquipWeaponRequest request = new EquipWeaponRequest(
            "invalid-weap",
            "Invalid Weapon",
            WeaponType.MELEE,
            Map.of(),
            "1d8",
            14,
            1
        );

        mockMvc.perform(post("/api/characters/test-char-2/equip-weapon")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"));
    }

    @Test
    void testDamageCharacter_ValidationFailed() throws Exception {
        mockMvc.perform(post("/api/characters/test-char-2/damage?amount=-5")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testHealCharacter_NegativeAmountValidationFailed() throws Exception {
        mockMvc.perform(post("/api/characters/test-char-2/heal?amount=-5")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testConsumeSpellSlot_SpellLevelBelowRangeValidationFailed() throws Exception {
        mockMvc.perform(post("/api/characters/test-wizard/spellcasting/consume-slot?spellLevel=-1")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testConsumeSpellSlot_SpellLevelAboveRangeValidationFailed() throws Exception {
        mockMvc.perform(post("/api/characters/test-wizard/spellcasting/consume-slot?spellLevel=10")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void testEquipArmor_Success() throws Exception {
        // 1. Create character with high dex (18 -> +4 mod)
        CreateCharacterRequest request = new CreateCharacterRequest(
            "test-char-dex",
            "Merisiel",
            1,
            10, 18, 12, 10, 10, 10,
            8, 0, 0, 2, 0
        );
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.armorClass").value(14)); // Base 10 + Dex 4 = 14

        // 2. Equip Full Plate (Max Dex 1, Armor bonus +8)
        EquipArmorRequest fullPlate = new EquipArmorRequest(
            "full-plate-1",
            "Full Plate",
            Map.of(StatType.ARMOR_CLASS, List.of(new ModifierDto(8, ModifierType.ARMOR, new ModifierSourceDto("plate-1", "Full Plate", SourceType.ITEM)))),
            1
        );
        mockMvc.perform(post("/api/characters/test-char-dex/equip-armor")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(fullPlate)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.armorClass").value(19)) // Base 10 + Dex 1 (capped) + 8 armor = 19
                .andExpect(jsonPath("$.equippedArmors[0].id").value("full-plate-1"));

        // 3. Unequip Full Plate
        mockMvc.perform(post("/api/characters/test-char-dex/unequip-armor?armorId=full-plate-1")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.armorClass").value(14)) // Base 10 + Dex 4 = 14
                .andExpect(jsonPath("$.equippedArmors").isEmpty());
    }

    @Test
    void testEquipArmor_ValidationFailed() throws Exception {
        EquipArmorRequest request = new EquipArmorRequest(
            "invalid-armor",
            "Invalid Armor",
            Map.of(),
            -1 // negative max dexterity bonus
        );

        mockMvc.perform(post("/api/characters/test-char-2/equip-armor")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"));
    }

    @Test
    void testSpellcastingFlow() throws Exception {
        // 1. Create Character
        CreateCharacterRequest createRequest = new CreateCharacterRequest(
            "test-wizard",
            "Ezren",
            1,
            8, 12, 12, 15, 13, 10,
            6, 0, 0, 0, 2
        );
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createRequest)))
                .andExpect(status().isCreated());

        // 2. Configure Spellcasting (3 Cantrips, 2 Level 1 spells)
        List<Integer> maxSlots = Arrays.asList(3, 2, 0, 0, 0, 0, 0, 0, 0, 0);
        ConfigureSpellcastingRequest configRequest = new ConfigureSpellcastingRequest(
            1, "INTELLIGENCE", maxSlots
        );

        mockMvc.perform(post("/api/characters/test-wizard/spellcasting")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(configRequest)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spellcasting.casterLevel").value(1))
                .andExpect(jsonPath("$.spellcasting.castingAttribute").value("INTELLIGENCE"))
                .andExpect(jsonPath("$.spellcasting.maxSlots[0]").value(3))
                .andExpect(jsonPath("$.spellcasting.remainingSlots[0]").value(3))
                .andExpect(jsonPath("$.spellcasting.maxSlots[1]").value(2))
                .andExpect(jsonPath("$.spellcasting.remainingSlots[1]").value(2))
                .andExpect(jsonPath("$.spellcasting.spellSaveDcs[0]").value(12)) // 10 + 0 + 2 = 12
                .andExpect(jsonPath("$.spellcasting.spellSaveDcs[1]").value(13)); // 10 + 1 + 2 = 13

        // 3. Consume Spell Slot (Level 1)
        mockMvc.perform(post("/api/characters/test-wizard/spellcasting/consume-slot?spellLevel=1")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spellcasting.remainingSlots[1]").value(1));

        // 4. Consume second slot (Level 1)
        mockMvc.perform(post("/api/characters/test-wizard/spellcasting/consume-slot?spellLevel=1")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spellcasting.remainingSlots[1]").value(0));

        // 5. Attempt to consume when remaining slots are 0 -> should throw and get 400 Bad Request
        mockMvc.perform(post("/api/characters/test-wizard/spellcasting/consume-slot?spellLevel=1")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Bad Request"))
                .andExpect(jsonPath("$.message").value("No spell slots remaining at level 1"));

        // 6. Rest the character and verify slots are restored
        mockMvc.perform(post("/api/characters/test-wizard/rest")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.spellcasting.remainingSlots[1]").value(2));
    }
    @Test
    void testRemoveConditionFlow() throws Exception {
        // 1. Create character
        CreateCharacterRequest createRequest = new CreateCharacterRequest(
            "test-char-condition",
            "Amiri",
            1,
            12, 10, 10, 10, 10, 10,
            12, 1, 0, 0, 0
        );
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createRequest)))
                .andExpect(status().isCreated());

        // 2. Apply condition modifying statistic
        ApplyConditionRequest sickened = new ApplyConditionRequest(
            "cond-sick", "Sickened",
            Map.of(StatType.FORTITUDE, List.of(new ModifierDto(-2, ModifierType.UNTYPED, new ModifierSourceDto("cond-sick", "Sickened", SourceType.CONDITION)))),
            null, null
        );
        mockMvc.perform(post("/api/characters/test-char-condition/apply-condition")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(sickened)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fortitudeSave").value(-2)) // Base 0 - 2 = -2
                .andExpect(jsonPath("$.activeConditions[0].id").value("cond-sick"));

        // 3. Delete condition through endpoint
        mockMvc.perform(delete("/api/characters/test-char-condition/conditions/cond-sick")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fortitudeSave").value(0)) // baseFortitude is 0
                .andExpect(jsonPath("$.activeConditions").isEmpty());
    }

    @Test
    void testCreateCharacter_DuplicateIdReturns409Conflict() throws Exception {
        CreateCharacterRequest request = new CreateCharacterRequest(
            "duplicate-char-id",
            "Valeros",
            1,
            14, 12, 12, 10, 10, 10,
            10, 1, 2, 0, 0
        );

        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("Conflict"))
                .andExpect(jsonPath("$.message").value("Character already exists: duplicate-char-id"));
    }

    @Test
    void testRestCharacter_FromNegativeHpRestoresFullHp_AndRejectsDeadCharacter() throws Exception {
        CreateCharacterRequest request = new CreateCharacterRequest(
            "rest-test-char",
            "Kyra",
            1,
            10, 10, 12, 10, 14, 10, // CON 12 (+1), Max HP = 11
            10, 0, 2, 0, 2
        );
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated());

        // Deal 15 damage -> current HP = -4 (unconscious, not dead since CON=12)
        mockMvc.perform(post("/api/characters/rest-test-char/damage?amount=15")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentHitPoints").value(-4))
                .andExpect(jsonPath("$.isConscious").value(false))
                .andExpect(jsonPath("$.isDead").value(false));

        // Rest should heal all accumulated damage (back to 11/11 HP)
        mockMvc.perform(post("/api/characters/rest-test-char/rest")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.currentDamage").value(0))
                .andExpect(jsonPath("$.currentHitPoints").value(11))
                .andExpect(jsonPath("$.isConscious").value(true));

        // Deal lethal damage (11 + 12 = 23) -> dead; rest should be rejected with 400
        mockMvc.perform(post("/api/characters/rest-test-char/damage?amount=23")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isDead").value(true));

        mockMvc.perform(post("/api/characters/rest-test-char/rest")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Cannot rest while dead"));
    }

    @Test
    void testEquipItem_InvalidModifierDtoReturnsStructuredFieldErrors() throws Exception {
        String invalidModifierJson = """
            {
              "id": "bad-ring",
              "name": "Broken Ring",
              "modifiers": {
                "ARMOR_CLASS": [
                  {
                    "value": 2,
                    "type": null,
                    "source": {
                      "id": " ",
                      "name": "",
                      "type": null
                    }
                  }
                ]
              }
            }
            """;

        mockMvc.perform(post("/api/characters/test-char-2/equip-item")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(invalidModifierJson))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors['modifiers[ARMOR_CLASS][0].type']").value("Modifier type cannot be null"))
                .andExpect(jsonPath("$.fieldErrors['modifiers[ARMOR_CLASS][0].source.id']").value("Modifier source ID cannot be blank"))
                .andExpect(jsonPath("$.fieldErrors['modifiers[ARMOR_CLASS][0].source.name']").value("Modifier source name cannot be blank"))
                .andExpect(jsonPath("$.fieldErrors['modifiers[ARMOR_CLASS][0].source.type']").value("Modifier source type cannot be null"));
    }

    @Test
    void testEtagIfMatchAndSymmetricDeleteEndpoints() throws Exception {
        CreateCharacterRequest request = new CreateCharacterRequest(
            "etag-char-1",
            "Seelah",
            2,
            16, 10, 14, 10, 12, 14,
            18, 2, 3, 0, 3
        );

        // Create returns ETag "0"
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""));

        // Matching If-Match "0" succeeds and increments ETag to "1"
        EquipItemRequest cloak = new EquipItemRequest(
            "cloak-1",
            "Cloak of Resistance +1",
            Map.of(StatType.WILL, List.of(new ModifierDto(1, ModifierType.RESISTANCE, new ModifierSourceDto("cloak-1", "Cloak", SourceType.ITEM))))
        );
        mockMvc.perform(post("/api/characters/etag-char-1/equip-item")
                .header("X-API-KEY", "default-dev-key")
                .header(HttpHeaders.IF_MATCH, "\"0\"")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(cloak)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""));

        // Stale If-Match "0" is rejected with 412 Precondition Failed
        mockMvc.perform(post("/api/characters/etag-char-1/damage?amount=3")
                .header("X-API-KEY", "default-dev-key")
                .header(HttpHeaders.IF_MATCH, "\"0\""))
                .andExpect(status().isPreconditionFailed())
                .andExpect(jsonPath("$.status").value(412))
                .andExpect(jsonPath("$.error").value("Precondition Failed"));

        // Malformed If-Match returns 400 Bad Request
        mockMvc.perform(post("/api/characters/etag-char-1/damage?amount=3")
                .header("X-API-KEY", "default-dev-key")
                .header(HttpHeaders.IF_MATCH, "not-a-version"))
                .andExpect(status().isBadRequest());

        // Symmetric DELETE /items/{itemId} removes equipped item with matching weak ETag W/"1" -> ETag "2"
        mockMvc.perform(delete("/api/characters/etag-char-1/items/cloak-1")
                .header("X-API-KEY", "default-dev-key")
                .header(HttpHeaders.IF_MATCH, "W/\"1\""))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"2\""))
                .andExpect(jsonPath("$.equippedItems").isEmpty());

        // Delete character with stale ETag returns 412, then matching ETag returns 204
        mockMvc.perform(delete("/api/characters/etag-char-1")
                .header("X-API-KEY", "default-dev-key")
                .header(HttpHeaders.IF_MATCH, "\"1\""))
                .andExpect(status().isPreconditionFailed());

        mockMvc.perform(delete("/api/characters/etag-char-1")
                .header("X-API-KEY", "default-dev-key")
                .header(HttpHeaders.IF_MATCH, "\"2\""))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/characters/etag-char-1")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isNotFound());
    }

    @Test
    void testOpenApiMarksLegacyPostUnequipEndpointsAsDeprecated() throws Exception {
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/characters/{id}/unequip-item'].post.deprecated").value(true))
                .andExpect(jsonPath("$.paths['/api/characters/{id}/unequip-weapon'].post.deprecated").value(true))
                .andExpect(jsonPath("$.paths['/api/characters/{id}/unequip-armor'].post.deprecated").value(true));
    }

    @Test
    void testValidationRejectsOversizedStringsExcessiveDiceAndMultipliersAs400() throws Exception {
        String tooLong = "x".repeat(256);
        CreateCharacterRequest oversizedChar = new CreateCharacterRequest(
            tooLong, tooLong, 41,
            10, 10, 10, 10, 10, 10,
            10, 1, 0, 0, 0
        );
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(oversizedChar)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors.id").exists())
                .andExpect(jsonPath("$.fieldErrors.name").exists())
                .andExpect(jsonPath("$.fieldErrors.level").exists());

        EquipWeaponRequest excessiveDiceWeapon = new EquipWeaponRequest(
            "dos-sword", "DoS Sword", WeaponType.MELEE, Map.of(), "101d6", 19, 11
        );
        mockMvc.perform(post("/api/characters/test-char-2/equip-weapon")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(excessiveDiceWeapon)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.fieldErrors.criticalMultiplier").exists());
    }

    @Test
    void testNoOpDeleteItemPreservesEtagWhileStillEnforcingIfMatch() throws Exception {
        CreateCharacterRequest request = new CreateCharacterRequest(
            "noop-etag-char", "Valeros", 1,
            14, 12, 12, 10, 10, 10,
            10, 1, 2, 0, 0
        );
        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""));

        // Removing a non-existent item succeeds with 200 OK and preserves ETag "0"
        mockMvc.perform(delete("/api/characters/noop-etag-char/items/non-existent")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .header(HttpHeaders.IF_MATCH, "\"0\""))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andExpect(jsonPath("$.version").value(0));

        // Stale If-Match still returns 412 Precondition Failed even for missing sub-resources
        mockMvc.perform(delete("/api/characters/noop-etag-char/items/non-existent")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .header(HttpHeaders.IF_MATCH, "\"99\""))
                .andExpect(status().isPreconditionFailed());
    }

    @Test
    void testListCharactersV1PaginationNameFilterAndIdempotentDamage() throws Exception {
        for (String[] pair : new String[][]{{"pg-c1", "Valeros Alpha"}, {"pg-c2", "Valeros Beta"}, {"pg-c3", "Seoni"}}) {
            CreateCharacterRequest req = new CreateCharacterRequest(
                pair[0], pair[1], 1, 14, 12, 12, 10, 10, 10, 20, 1, 2, 0, 0
            );
            mockMvc.perform(post("/api/v1/characters")
                    .header("X-API-KEY", "default-dev-key")
                    .header("X-Forwarded-For", "198.51.100.14")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isCreated());
        }

        // Case-insensitive name filter + page size 1
        mockMvc.perform(get("/api/v1/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .param("name", "valeros")
                .param("page", "0")
                .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value("pg-c1"))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(1))
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.hasNext").value(true));

        mockMvc.perform(get("/api/v1/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .param("name", "valeros")
                .param("page", "1")
                .param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].id").value("pg-c2"))
                .andExpect(jsonPath("$.hasNext").value(false));

        // Idempotency-Key deduplicates POST /api/v1/characters/{id}/damage?amount=6 and detects param mismatch
        mockMvc.perform(post("/api/v1/characters/pg-c1/damage")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .header(IdempotencyFilter.HEADER_IDEMPOTENCY_KEY, "dmg-idem-1")
                .param("amount", "6"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(jsonPath("$.currentDamage").value(6));

        mockMvc.perform(post("/api/v1/characters/pg-c1/damage")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .header(IdempotencyFilter.HEADER_IDEMPOTENCY_KEY, "dmg-idem-1")
                .param("amount", "6"))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""))
                .andExpect(header().string(IdempotencyFilter.HEADER_IDEMPOTENT_REPLAYED, "true"))
                .andExpect(jsonPath("$.currentDamage").value(6));

        // Different query parameter with same Idempotency-Key returns 409 Conflict
        mockMvc.perform(post("/api/v1/characters/pg-c1/damage")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .header(IdempotencyFilter.HEADER_IDEMPOTENCY_KEY, "dmg-idem-1")
                .param("amount", "9"))
                .andExpect(status().isConflict());
    }

    @Test
    void testLegacyPostUnequipEmitsDeprecationHeaderAndIsExcludedFromV1() throws Exception {
        CreateCharacterRequest req = new CreateCharacterRequest(
            "legacy-dep-char", "Valeros", 1, 14, 12, 12, 10, 10, 10, 10, 1, 2, 0, 0
        );
        mockMvc.perform(post("/api/v1/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        // Legacy unversioned route stays operational with Deprecation: true header
        mockMvc.perform(post("/api/characters/legacy-dep-char/unequip-item")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .param("itemId", "missing-item"))
                .andExpect(status().isOk())
                .andExpect(header().string("Deprecation", "true"));

        // Deprecated POST unequip routes are NOT exposed under /api/v1/characters
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/characters/{id}/unequip-item']").doesNotExist())
                .andExpect(jsonPath("$.paths['/api/v1/characters']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/combat/attack']").exists())
                .andExpect(jsonPath("$.paths['/api/v1/encounters']").exists());
    }

    @Test
    void testExplainStatsV1ReturnsSuppressedModifiersArmorCapAndWeaponBreakdown() throws Exception {
        CreateCharacterRequest req = new CreateCharacterRequest(
            "explain-api-char", "Valeros", 1,
            16, 18, 12, 10, 10, 10,
            12, 1, 2, 4, 0
        );
        mockMvc.perform(post("/api/v1/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated());

        EquipArmorRequest armor = new EquipArmorRequest(
            "scale-mail", "Scale Mail",
            Map.of(StatType.ARMOR_CLASS, List.of(new ModifierDto(5, ModifierType.ARMOR, new ModifierSourceDto("scale-mail", "Scale Mail", SourceType.ITEM)))),
            3
        );
        mockMvc.perform(post("/api/v1/characters/explain-api-char/equip-armor")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(armor)))
                .andExpect(status().isOk());

        EquipItemRequest bracers = new EquipItemRequest(
            "bracers-2", "Bracers of Armor +2",
            Map.of(StatType.ARMOR_CLASS, List.of(new ModifierDto(2, ModifierType.ARMOR, new ModifierSourceDto("bracers-2", "Bracers +2", SourceType.ITEM))))
        );
        mockMvc.perform(post("/api/v1/characters/explain-api-char/equip-item")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(bracers)))
                .andExpect(status().isOk());

        EquipWeaponRequest sword = new EquipWeaponRequest(
            "magic-blade", "Longsword +1", WeaponType.MELEE,
            Map.of(StatType.ATTACK_ROLL, List.of(new ModifierDto(1, ModifierType.ENHANCEMENT, new ModifierSourceDto("magic-blade", "Longsword +1", SourceType.ITEM)))),
            "1d8+1", 19, 2
        );
        mockMvc.perform(post("/api/v1/characters/explain-api-char/equip-weapon")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(sword)))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/characters/explain-api-char/stats/ARMOR_CLASS/explain")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statType").value("ARMOR_CLASS"))
                .andExpect(jsonPath("$.armorMaxDexBonus").value(3))
                .andExpect(jsonPath("$.armorDexCapApplied").value(true))
                .andExpect(jsonPath("$.finalValue").value(18))
                .andExpect(jsonPath("$.suppressedModifiers.length()").value(1))
                .andExpect(jsonPath("$.suppressedModifiers[0].reason").value("NON_STACKING_TYPE_SUPERSEDED"));

        mockMvc.perform(get("/api/v1/characters/explain-api-char/stats/ATTACK_ROLL/explain")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14")
                .param("weaponId", "magic-blade"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weaponId").value("magic-blade"))
                .andExpect(jsonPath("$.finalValue").value(5));

        mockMvc.perform(get("/api/v1/characters/explain-api-char/stats/explain")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.14"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ARMOR_CLASS.finalValue").value(18))
                .andExpect(jsonPath("$.FORTITUDE.finalValue").value(3));
    }

}

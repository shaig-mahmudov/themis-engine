package com.themis.engine.api.combat;

import com.themis.engine.IntegrationTest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.api.combat.request.ResolveAttackRequest;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.DiceRoll;
import com.themis.engine.domain.EquippableItem;
import com.themis.engine.domain.Modifier;
import com.themis.engine.domain.ModifierSource;
import com.themis.engine.domain.ModifierType;
import com.themis.engine.domain.SourceType;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.Weapon;
import com.themis.engine.domain.WeaponType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
@Transactional
class CombatControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CharacterStore characterStore;

    @Test
    void testResolveAttack_Success() throws Exception {
        // 1. Create attacker (Valeros, Str 14 (+2), BAB +1)
        Character attacker = new Character(
            "attacker-id", "Valeros", 1,
            14, 10, 10, 10, 10, 10,
            10, 1, 0, 0, 0
        );
        // Equip weapon (Longsword 1d8, threat 19, mult 2)
        Weapon longsword = new Weapon(
            "lswd", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2
        );
        attacker.equipWeapon(longsword);
        characterStore.save(attacker);

        // 2. Create target (Goblin, AC 15, Max HP 10)
        Character target = new Character(
            "target-id", "Goblin", 1,
            10, 10, 10, 10, 10, 10,
            10, 0, 0, 0, 0
        );
        target.equip(new EquippableItem("goblin-shield", "Shield", 
            Map.of(StatType.ARMOR_CLASS, List.of(new Modifier(5, ModifierType.SHIELD, new ModifierSource("goblin-shield", "Shield", SourceType.ITEM))))));
        characterStore.save(target);

        // 3. Resolve attack: d20Roll = 12. Total attack = 12 + 1 (BAB) + 2 (Str) = 15. AC is 15. -> Hit!
        ResolveAttackRequest attackReq = new ResolveAttackRequest(
            "attacker-id",
            "target-id",
            "lswd",
            12
        );

        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(attackReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isHit").value(true))
                .andExpect(jsonPath("$.isCritical").value(false))
                .andExpect(jsonPath("$.attackRoll").value(15))
                .andExpect(jsonPath("$.damageDealt").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
    }

    @Test
    void testResolveAttack_ConsumesStandardAction_AndFailsOnConsecutiveAttacks() throws Exception {
        // 1. Create attacker (Valeros, Str 14 (+2), BAB +1)
        Character attacker = new Character(
            "attacker-id-2", "Valeros", 1,
            14, 10, 10, 10, 10, 10,
            10, 1, 0, 0, 0
        );
        Weapon longsword = new Weapon(
            "lswd2", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2
        );
        attacker.equipWeapon(longsword);
        characterStore.save(attacker);

        // 2. Create target (Goblin, AC 10, Max HP 10)
        Character target = new Character(
            "target-id-2", "Goblin", 1,
            10, 10, 10, 10, 10, 10,
            10, 0, 0, 0, 0
        );
        characterStore.save(target);

        ResolveAttackRequest attackReq = new ResolveAttackRequest(
            "attacker-id-2",
            "target-id-2",
            "lswd2",
            12
        );

        // First attack succeeds
        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(attackReq)))
                .andExpect(status().isOk());

        // Second attack fails because standard action is already used
        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(attackReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Action Not Available"))
                .andExpect(jsonPath("$.message").value("Cannot attack: standard action already consumed in current turn"))
                .andExpect(jsonPath("$.details[0]").value("actionType=STANDARD"));

        // Reset turn state via start-turn endpoint
        mockMvc.perform(post("/api/characters/attacker-id-2/start-turn")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnState.standardUsed").value(false));

        // Third attack now succeeds again
        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(attackReq)))
                .andExpect(status().isOk());
    }

    @Test
    void testResolveAttack_ValidationFailedWithStructuredFieldErrors() throws Exception {
        ResolveAttackRequest invalidReq = new ResolveAttackRequest(
            " ",
            "",
            "lswd",
            25
        );

        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidReq)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors.attackerId").value("Attacker ID cannot be blank"))
                .andExpect(jsonPath("$.fieldErrors.targetId").value("Target ID cannot be blank"))
                .andExpect(jsonPath("$.fieldErrors.d20Roll").value("d20 roll cannot be greater than 20"));
    }

    @Test
    void testResolveAttack_MalformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{malformed-json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Malformed Request Body"));
    }

    @Test
    void testResolveAttack_MissingCombatantReturns404NotFound() throws Exception {
        ResolveAttackRequest missingAttacker = new ResolveAttackRequest(
            "nonexistent-attacker",
            "nonexistent-target",
            "lswd",
            12
        );

        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(missingAttacker)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").value("Attacker character not found: nonexistent-attacker"));
    }

    @Test
    void testResolveAttack_LethalSelfAttackSucceedsAndPersistsDeadState() throws Exception {
        Character selfAttacker = new Character(
            "self-attacker-id", "Self Hero", 1,
            16, 10, 10, 10, 10, 10,
            10, 5, 0, 0, 0
        );
        Weapon lethalBlade = new Weapon(
            "lethal-blade", "Lethal Blade", WeaponType.MELEE,
            Map.of(StatType.DAMAGE_ROLL, List.of(
                new Modifier(20, ModifierType.UNTYPED, new ModifierSource("lethal-blade", "Lethal Blade", SourceType.ITEM))
            )),
            DiceRoll.parse("1d8"), 20, 2
        );
        selfAttacker.equipWeapon(lethalBlade);
        characterStore.save(selfAttacker);

        ResolveAttackRequest selfAttack = new ResolveAttackRequest(
            "self-attacker-id",
            "self-attacker-id",
            "lethal-blade",
            15
        );

        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(selfAttack)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isHit").value(true))
                .andExpect(jsonPath("$.damageDealt").value(org.hamcrest.Matchers.greaterThanOrEqualTo(24)));

        mockMvc.perform(get("/api/characters/self-attacker-id")
                .header("X-API-KEY", "default-dev-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.isDead").value(true))
                .andExpect(jsonPath("$.turnState.standardUsed").value(true));
    }
}

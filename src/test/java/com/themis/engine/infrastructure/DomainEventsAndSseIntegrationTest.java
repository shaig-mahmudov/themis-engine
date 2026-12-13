package com.themis.engine.infrastructure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.IntegrationTest;
import com.themis.engine.api.character.request.ApplyConditionRequest;
import com.themis.engine.api.character.request.CreateCharacterRequest;
import com.themis.engine.api.character.request.EquipWeaponRequest;
import com.themis.engine.api.combat.request.ResolveAttackRequest;
import com.themis.engine.api.common.dto.ModifierDto;
import com.themis.engine.api.common.dto.ModifierSourceDto;
import com.themis.engine.api.encounter.request.AddParticipantRequest;
import com.themis.engine.api.encounter.request.CreateEncounterRequest;
import com.themis.engine.api.encounter.request.StartEncounterRequest;
import com.themis.engine.application.event.CommittedEventSubscriptionRegistry;
import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.ModifierType;
import com.themis.engine.domain.SourceType;
import com.themis.engine.domain.StatType;
import com.themis.engine.domain.WeaponType;
import com.themis.engine.domain.event.CharacterDamagedEvent;
import com.themis.engine.domain.event.DomainEventPublisher;
import com.themis.engine.domain.event.DomainEventStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies AFTER_COMMIT persistence to {@code domain_audit_events}, rollback isolation,
 * paginated event history APIs, and live SSE streaming under Spring Security.
 */
@IntegrationTest
@IntegrationTest.ResetDatabase
class DomainEventsAndSseIntegrationTest {

    private static final String CLIENT_IP = "198.51.100.16";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private DomainEventPublisher domainEventPublisher;

    @Autowired
    private DomainEventStore domainEventStore;

    @Autowired
    private CommittedEventSubscriptionRegistry subscriptionRegistry;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Test
    void committedCombatFlowPersistsAuditEventsForEncounterAndCharacters() throws Exception {
        mockMvc.perform(post("/api/v1/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateCharacterRequest(
                    "evt-hero", "Valeros", 2, 16, 12, 12, 10, 10, 10, 20, 2, 2, 1, 0
                ))))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/characters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateCharacterRequest(
                    "evt-goblin", "Goblin", 1, 10, 12, 10, 10, 10, 8, 12, 0, 0, 1, 0
                ))))
            .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/characters/evt-hero/equip-weapon")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new EquipWeaponRequest(
                    "evt-sword", "Longsword", WeaponType.MELEE, Map.of(), "1d8", 19, 2
                ))))
            .andExpect(status().isOk());

        // Apply 1-round Bless condition on evt-hero that will expire when evt-hero's turn begins
        mockMvc.perform(post("/api/v1/characters/evt-hero/apply-condition")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new ApplyConditionRequest(
                    "cond-bless",
                    "Bless",
                    Map.of(StatType.ATTACK_ROLL, List.of(
                        new ModifierDto(1, ModifierType.MORALE, new ModifierSourceDto("cond-bless", "Bless", SourceType.CONDITION))
                    )),
                    1,
                    "bless"
                ))))
            .andExpect(status().isOk());

        String encJson = mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateEncounterRequest("Audit Flow"))))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String encounterId = objectMapper.readTree(encJson).get("id").asText();

        for (String id : List.of("evt-goblin", "evt-hero")) {
            mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/participants")
                    .header("X-API-KEY", "default-dev-key")
                    .header("X-Forwarded-For", CLIENT_IP)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(new AddParticipantRequest(id, CombatantType.CHARACTER, null, null))))
                .andExpect(status().isOk());
        }

        // Goblin acts first (18), Valeros acts second (10)
        mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/start")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new StartEncounterRequest(Map.of("evt-goblin", 18, "evt-hero", 10)))))
            .andExpect(status().isOk());

        // Advance turn to Valeros (expires Bless condition and emits TURN_ADVANCED + CONDITION_EXPIRED)
        mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/next-turn")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP))
            .andExpect(status().isOk());

        // Valeros attacks Goblin within encounter context
        mockMvc.perform(post("/api/v1/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new ResolveAttackRequest("evt-hero", "evt-goblin", "evt-sword", 15, encounterId))))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/end")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP))
            .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/encounters/" + encounterId + "/events")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .param("page", "0")
                .param("size", "20"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[?(@.eventType=='ENCOUNTER_STARTED')]").exists())
            .andExpect(jsonPath("$.items[?(@.eventType=='TURN_ADVANCED')]").exists())
            .andExpect(jsonPath("$.items[?(@.eventType=='CONDITION_EXPIRED')]").exists())
            .andExpect(jsonPath("$.items[?(@.eventType=='ATTACK_RESOLVED')]").exists())
            .andExpect(jsonPath("$.items[?(@.eventType=='ENCOUNTER_COMPLETED')]").exists());

        // Target character also sees ATTACK_RESOLVED in its own event stream
        mockMvc.perform(get("/api/v1/characters/evt-goblin/events")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[?(@.eventType=='ATTACK_RESOLVED')]").exists());

        mockMvc.perform(get("/api/v1/characters/evt-hero/events")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[?(@.eventType=='CONDITION_APPLIED')]").exists())
            .andExpect(jsonPath("$.items[?(@.eventType=='CONDITION_EXPIRED')]").exists())
            .andExpect(jsonPath("$.items[?(@.eventType=='ATTACK_RESOLVED')]").exists());
    }

    @Test
    void sseStreamDeliversCommittedTurnEventsAndEnforcesRollbackIsolation() throws Exception {
        String encJson = mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateEncounterRequest("SSE Encounter"))))
            .andExpect(status().isCreated())
            .andReturn().getResponse().getContentAsString();
        String encounterId = objectMapper.readTree(encJson).get("id").asText();

        mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/participants")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new AddParticipantRequest("lair-sse", CombatantType.LAIR_ACTION, "Trap", 0))))
            .andExpect(status().isOk());

        mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/start")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP))
            .andExpect(status().isOk());

        // Open real SSE stream for this encounter
        MvcResult sseResult = mockMvc.perform(get("/api/v1/encounters/" + encounterId + "/stream")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP))
            .andExpect(request().asyncStarted())
            .andReturn();

        // Rolled-back transaction must NOT persist audit rows or push SSE events
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            domainEventPublisher.publish(new CharacterDamagedEvent("rollback-char", 7, 10, true, false));
            status.setRollbackOnly();
        });
        assertThat(domainEventStore.findByCharacterId("rollback-char", 0, 10).items()).isEmpty();

        // Stale If-Match precondition failure (412) must not emit ENCOUNTER_COMPLETED
        mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/end")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP)
                .header(HttpHeaders.IF_MATCH, "\"99\""))
            .andExpect(status().isPreconditionFailed());

        // Committed next-turn emits TURN_ADVANCED to the open SSE stream
        mockMvc.perform(post("/api/v1/encounters/" + encounterId + "/next-turn")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", CLIENT_IP))
            .andExpect(status().isOk());

        subscriptionRegistry.closeAll();

        String sseBody = mockMvc.perform(asyncDispatch(sseResult))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        assertThat(sseBody).contains("event:connected");
        assertThat(sseBody).contains("event:TURN_ADVANCED");
        assertThat(sseBody).contains(encounterId);
        assertThat(sseBody).doesNotContain("rollback-char");
        assertThat(sseBody).doesNotContain("ENCOUNTER_COMPLETED");
        assertThat(subscriptionRegistry.activeSubscriberCount()).isZero();
    }
}

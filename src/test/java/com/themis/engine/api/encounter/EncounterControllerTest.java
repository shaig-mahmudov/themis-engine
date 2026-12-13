package com.themis.engine.api.encounter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.IntegrationTest;
import com.themis.engine.api.character.request.CreateCharacterRequest;
import com.themis.engine.api.encounter.request.AddParticipantRequest;
import com.themis.engine.api.encounter.request.CreateEncounterRequest;
import com.themis.engine.api.encounter.request.StartEncounterRequest;
import com.themis.engine.domain.CombatantType;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
@Transactional
class EncounterControllerTest {

    private static final String CLIENT_IP = "198.51.100.12";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void testFullEncounterFlow() throws Exception {
        // 1. Create a character to act as a participant
        CreateCharacterRequest charRequest = new CreateCharacterRequest(
            "char-v",
            "Valeros",
            1,
            10, 14, 10, 10, 10, 10, // Dex Mod is +2
            10, 1, 0, 0, 0
        );

        mockMvc.perform(post("/api/characters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(charRequest)))
                .andExpect(status().isCreated());

        // Consume Standard Action on Valeros to check if nextTurn() resets it later
        mockMvc.perform(post("/api/characters/char-v/consume-action")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .param("type", "STANDARD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnState.standardUsed").value(true));

        // 2. Create Encounter
        CreateEncounterRequest createReq = new CreateEncounterRequest("Goblin Skirmish");
        String encounterJson = mockMvc.perform(post("/api/encounters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Goblin Skirmish"))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn().getResponse().getContentAsString();

        String encounterId = objectMapper.readTree(encounterJson).get("id").asText();

        // 3. Add Character Participant
        AddParticipantRequest addCharReq = new AddParticipantRequest(
            "char-v",
            CombatantType.CHARACTER,
            null,
            null
        );
        mockMvc.perform(post("/api/encounters/" + encounterId + "/participants")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(addCharReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participants[0].combatantId").value("char-v"))
                .andExpect(jsonPath("$.participants[0].name").value("Valeros"))
                .andExpect(jsonPath("$.participants[0].dexterityModifier").value(2));

        // 4. Add Lair Action Participant (non-character)
        AddParticipantRequest addLairReq = new AddParticipantRequest(
            "lair-1",
            CombatantType.LAIR_ACTION,
            "Lair Hazard",
            0
        );
        mockMvc.perform(post("/api/encounters/" + encounterId + "/participants")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(addLairReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.participants[1].combatantId").value("lair-1"))
                .andExpect(jsonPath("$.participants[1].name").value("Lair Hazard"));

        // 5. Start Encounter with manual rolls
        // Valeros: Roll 10 -> Total = 10 + 2 = 12
        // Lair Hazard: Roll 15 -> Total = 15 + 0 = 15
        StartEncounterRequest startReq = new StartEncounterRequest(Map.of(
            "char-v", 10,
            "lair-1", 15
        ));

        mockMvc.perform(post("/api/encounters/" + encounterId + "/start")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(startReq)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"))
                .andExpect(jsonPath("$.currentRound").value(1))
                .andExpect(jsonPath("$.participants[0].combatantId").value("lair-1")) // Lair Hazard goes first (15 total)
                .andExpect(jsonPath("$.participants[1].combatantId").value("char-v")) // Valeros goes second (12 total)
                .andExpect(jsonPath("$.activeParticipant.combatantId").value("lair-1"));

        // 6. Get Encounter to verify GET endpoint
        mockMvc.perform(get("/api/encounters/" + encounterId)
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACTIVE"));

        // 7. Advance turn to Valeros. Since Valeros is a character, his turn state should be reset!
        mockMvc.perform(post("/api/encounters/" + encounterId + "/next-turn")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.activeParticipant.combatantId").value("char-v"));

        // Retrieve Valeros and check that standardUsed has been reset back to false!
        mockMvc.perform(get("/api/characters/char-v")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnState.standardUsed").value(false));

        // 8. End Encounter
        mockMvc.perform(post("/api/encounters/" + encounterId + "/end")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void testStartEncounter_InvalidManualRollRejectedAtBoundary() throws Exception {
        StartEncounterRequest invalidStart = new StartEncounterRequest(Map.of("char-v", 25));

        mockMvc.perform(post("/api/encounters/enc-1/start")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidStart)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors['manualRolls[char-v]']").value("Manual initiative roll cannot be greater than 20"));
    }

    @Test
    void testAddParticipant_InvalidPayloadRejectedWithFieldErrors() throws Exception {
        AddParticipantRequest invalidParticipant = new AddParticipantRequest(" ", null, null, null);

        mockMvc.perform(post("/api/encounters/enc-1/participants")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(invalidParticipant)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("Validation Failed"))
                .andExpect(jsonPath("$.fieldErrors.combatantId").value("Combatant ID cannot be blank"))
                .andExpect(jsonPath("$.fieldErrors.combatantType").value("Combatant Type cannot be null"));
    }

    @Test
    void testEncounterMutations_MissingEncounterReturns404NotFound() throws Exception {
        mockMvc.perform(post("/api/encounters/does-not-exist/next-turn")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("Not Found"))
                .andExpect(jsonPath("$.message").value("Encounter not found: does-not-exist"));

        mockMvc.perform(post("/api/encounters/does-not-exist/end")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404));
    }

    @Test
    void testEncounterEtagIfMatchAndDelete() throws Exception {
        CreateEncounterRequest createReq = new CreateEncounterRequest("ETag Encounter");
        String encounterJson = mockMvc.perform(post("/api/encounters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isCreated())
                .andExpect(header().string(HttpHeaders.ETAG, "\"0\""))
                .andReturn().getResponse().getContentAsString();
        String encounterId = objectMapper.readTree(encounterJson).get("id").asText();

        // Stale If-Match rejected with 412
        mockMvc.perform(post("/api/encounters/" + encounterId + "/end")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .header(HttpHeaders.IF_MATCH, "\"5\""))
                .andExpect(status().isPreconditionFailed());

        // Matching If-Match succeeds and bumps ETag to "1"
        mockMvc.perform(post("/api/encounters/" + encounterId + "/end")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .header(HttpHeaders.IF_MATCH, "\"0\""))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"1\""));

        // Delete with matching ETag returns 204 and subsequent GET returns 404
        mockMvc.perform(delete("/api/encounters/" + encounterId)
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .header(HttpHeaders.IF_MATCH, "\"1\""))
                .andExpect(status().isNoContent());

        mockMvc.perform(get("/api/encounters/" + encounterId)
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isNotFound());
    }

    @Test
    void testRemoveParticipantAndCharacterDeleteConflictGuard() throws Exception {
        // 1. Create two characters
        for (String id : java.util.List.of("guard-char-1", "guard-char-2")) {
            CreateCharacterRequest req = new CreateCharacterRequest(
                id, id.equals("guard-char-1") ? "Valeros" : "Seoni", 1,
                12, 12, 12, 10, 10, 10,
                10, 1, 0, 0, 0
            );
            mockMvc.perform(post("/api/characters")
                    .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(req)))
                    .andExpect(status().isCreated());
        }

        // Consume standard action on guard-char-2 so we can verify startTurn fires when guard-char-1 is removed
        mockMvc.perform(post("/api/characters/guard-char-2/consume-action")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .param("type", "STANDARD"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnState.standardUsed").value(true));

        // 2. Create encounter and add both characters
        String encJson = mockMvc.perform(post("/api/encounters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateEncounterRequest("Guard Test"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String encounterId = objectMapper.readTree(encJson).get("id").asText();

        for (String id : java.util.List.of("guard-char-1", "guard-char-2")) {
            mockMvc.perform(post("/api/encounters/" + encounterId + "/participants")
                    .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(objectMapper.writeValueAsString(new AddParticipantRequest(id, CombatantType.CHARACTER, null, null))))
                    .andExpect(status().isOk());
        }

        // 3. Deleting character in PENDING encounter fails with 409 Conflict
        mockMvc.perform(delete("/api/characters/guard-char-1")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isConflict());

        // 4. Start encounter (guard-char-1 goes first: 18 vs 10)
        StartEncounterRequest startReq = new StartEncounterRequest(Map.of("guard-char-1", 18, "guard-char-2", 10));
        mockMvc.perform(post("/api/encounters/" + encounterId + "/start")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(startReq)))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"3\""))
                .andExpect(jsonPath("$.activeParticipant.combatantId").value("guard-char-1"));

        // Deleting character in ACTIVE encounter still fails with 409 Conflict
        mockMvc.perform(delete("/api/characters/guard-char-1")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isConflict());

        // 5. Remove active participant with matching If-Match -> advances turn to guard-char-2 and bumps ETag
        mockMvc.perform(delete("/api/encounters/" + encounterId + "/participants/guard-char-1")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .header(HttpHeaders.IF_MATCH, "\"3\""))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.ETAG, "\"4\""))
                .andExpect(jsonPath("$.participants.length()").value(1))
                .andExpect(jsonPath("$.activeParticipant.combatantId").value("guard-char-2"));

        // Verify guard-char-2's turn started (standardUsed reset to false)
        mockMvc.perform(get("/api/characters/guard-char-2")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.turnState.standardUsed").value(false));

        // Now guard-char-1 can be deleted cleanly (204)
        mockMvc.perform(delete("/api/characters/guard-char-1")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isNoContent());

        // 6. End encounter -> guard-char-2 belongs only to COMPLETED encounter, so deletion succeeds (204)
        mockMvc.perform(post("/api/encounters/" + encounterId + "/end")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .header(HttpHeaders.IF_MATCH, "\"4\""))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        mockMvc.perform(delete("/api/characters/guard-char-2")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isNoContent());
    }

    @Test
    void testListEncountersV1StatusFilterAndPagination() throws Exception {
        String enc1Json = mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateEncounterRequest("Pending Enc"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String enc1Id = objectMapper.readTree(enc1Json).get("id").asText();

        String enc2Json = mockMvc.perform(post("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new CreateEncounterRequest("Active Enc"))))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        String enc2Id = objectMapper.readTree(enc2Json).get("id").asText();

        mockMvc.perform(post("/api/v1/encounters/" + enc2Id + "/participants")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(new AddParticipantRequest("lair-pg", CombatantType.LAIR_ACTION, "Trap", 0))))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/encounters/" + enc2Id + "/start")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .param("status", "ACTIVE")
                .param("page", "0")
                .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].id").value(enc2Id))
                .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(get("/api/v1/encounters")
                .header("X-API-KEY", "default-dev-key").header("X-Forwarded-For", CLIENT_IP)
                .param("status", "PENDING")
                .param("page", "0")
                .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[?(@.id=='" + enc1Id + "')]").exists());
    }
}

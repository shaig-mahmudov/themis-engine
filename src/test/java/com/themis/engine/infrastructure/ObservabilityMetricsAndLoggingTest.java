package com.themis.engine.infrastructure;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.LoggingEvent;
import ch.qos.logback.core.ConsoleAppender;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.IntegrationTest;
import com.themis.engine.api.combat.request.ResolveAttackRequest;
import com.themis.engine.api.common.error.GlobalExceptionHandler;
import com.themis.engine.application.character.CharacterCommandService;
import com.themis.engine.application.combat.CombatCommandService;
import com.themis.engine.application.combat.command.ResolveAttackCommand;
import com.themis.engine.application.encounter.EncounterCommandService;
import com.themis.engine.application.encounter.command.AddParticipantCommand;
import com.themis.engine.application.encounter.command.StartEncounterCommand;
import com.themis.engine.domain.ActionNotAvailableException;
import com.themis.engine.domain.Character;
import com.themis.engine.domain.CharacterStore;
import com.themis.engine.domain.CombatantType;
import com.themis.engine.domain.DiceRoll;
import com.themis.engine.domain.Encounter;
import com.themis.engine.domain.EncounterStore;
import com.themis.engine.domain.RuleEngine;
import com.themis.engine.domain.Weapon;
import com.themis.engine.domain.WeaponType;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.random.RandomGenerator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IntegrationTest
@Transactional
class ObservabilityMetricsAndLoggingTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CharacterStore characterStore;

    @Autowired
    private CharacterCommandService characterCommandService;

    @Test
    void prometheusEndpointExposesCombatAttackAndCharacterOperationMetrics() throws Exception {
        Character attacker = new Character("obs-attacker", "Valeros", 1, 16, 12, 12, 10, 10, 10, 12, 2, 2, 1, 0);
        attacker.equipWeapon(new Weapon("obs-sword", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2));
        characterStore.save(attacker);

        Character target = new Character("obs-target", "Goblin", 1, 10, 10, 10, 10, 10, 10, 10, 0, 0, 0, 0);
        characterStore.save(target);

        characterCommandService.damageCharacter("obs-target", 2);

        ResolveAttackRequest attackReq = new ResolveAttackRequest("obs-attacker", "obs-target", "obs-sword", 15, null);
        mockMvc.perform(post("/api/combat/attack")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.13")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(attackReq)))
            .andExpect(status().isOk());

        mockMvc.perform(get("/actuator/prometheus")
                .header("X-API-KEY", "default-dev-key")
                .header("X-Forwarded-For", "198.51.100.13"))
            .andExpect(status().isOk())
            .andExpect(content().string(org.hamcrest.Matchers.containsString("themis_combat_attack_count_total")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("themis_combat_attack_time_seconds")))
            .andExpect(content().string(org.hamcrest.Matchers.containsString("themis_character_operation_count_total")));
    }

    @Test
    void characterCommandServiceRecordsMetricsAndPopulatesMdc() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CharacterStore store = mock(CharacterStore.class);
        Character hero = new Character("obs-char-1", "Seelah", 1, 16, 10, 14, 10, 12, 14, 12, 1, 2, 0, 2);

        AtomicReference<String> observedCharacterId = new AtomicReference<>();
        when(store.findFreshById("obs-char-1")).thenAnswer(inv -> {
            observedCharacterId.set(MDC.get("characterId"));
            return Optional.of(hero);
        });
        when(store.findFreshById("missing-char")).thenReturn(Optional.empty());
        when(store.save(any(Character.class))).thenAnswer(inv -> inv.getArgument(0));

        CharacterCommandService service = new CharacterCommandService(store, registry);
        service.damageCharacter("obs-char-1", 4);
        assertThat(observedCharacterId.get()).isEqualTo("obs-char-1");
        assertThat(MDC.get("characterId")).isNull();
        assertThat(registry.counter(CharacterCommandService.METRIC_CHARACTER_OPERATION_COUNT, "operation", "damage", "outcome", "success").count()).isEqualTo(1.0);
        assertThat(registry.timer(CharacterCommandService.METRIC_CHARACTER_OPERATION_TIME, "operation", "damage", "outcome", "success").count()).isEqualTo(1L);

        service.healCharacter("missing-char", 2);
        assertThat(MDC.get("characterId")).isNull();
        assertThat(registry.counter(CharacterCommandService.METRIC_CHARACTER_OPERATION_COUNT, "operation", "heal", "outcome", "not_found").count()).isEqualTo(1.0);
    }

    @Test
    void combatCommandServiceRecordsMicrometerMetricsAndPopulatesMdc() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        CharacterStore store = mock(CharacterStore.class);
        RandomGenerator rng = mock(RandomGenerator.class);
        when(rng.nextInt(1, 9)).thenReturn(5);

        Character attacker = new Character("mdc-attacker", "Valeros", 1, 14, 10, 10, 10, 10, 10, 10, 1, 0, 0, 0);
        attacker.equipWeapon(new Weapon("mdc-sword", "Longsword", WeaponType.MELEE, Map.of(), DiceRoll.parse("1d8"), 19, 2));
        Character target = new Character("mdc-target", "Goblin", 1, 10, 10, 10, 10, 10, 10, 10, 0, 0, 0, 0);

        AtomicReference<String> observedCharacterId = new AtomicReference<>();
        when(store.findFreshById("mdc-attacker")).thenAnswer(inv -> {
            observedCharacterId.set(MDC.get("characterId"));
            return Optional.of(attacker);
        });
        when(store.findFreshById("mdc-target")).thenReturn(Optional.of(target));
        when(store.save(any())).thenAnswer(inv -> inv.getArgument(0));

        CombatCommandService service = new CombatCommandService(store, new RuleEngine(), rng, registry);
        service.resolveAttack(new ResolveAttackCommand("mdc-attacker", "mdc-target", "mdc-sword", 15));

        assertThat(observedCharacterId.get()).isEqualTo("mdc-attacker");
        assertThat(MDC.get("characterId")).isNull();
        assertThat(registry.counter(CombatCommandService.METRIC_ATTACK_COUNT, "outcome", "hit").count()).isEqualTo(1.0);
        assertThat(registry.timer(CombatCommandService.METRIC_ATTACK_TIME, "outcome", "hit").count()).isEqualTo(1L);

        // Second attack in same turn records action_unavailable outcome
        assertThatThrownBy(() -> service.resolveAttack(new ResolveAttackCommand("mdc-attacker", "mdc-target", "mdc-sword", 15)))
            .isInstanceOf(ActionNotAvailableException.class);
        assertThat(registry.counter(CombatCommandService.METRIC_ATTACK_COUNT, "outcome", "action_unavailable").count()).isEqualTo(1.0);
        assertThat(MDC.get("characterId")).isNull();
    }

    @Test
    void encounterCommandServiceRecordsLifecycleMetricsAndPopulatesMdc() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        EncounterStore encounterStore = mock(EncounterStore.class);
        CharacterStore charStore = mock(CharacterStore.class);
        RandomGenerator rng = mock(RandomGenerator.class);

        when(encounterStore.save(any(Encounter.class))).thenAnswer(inv -> inv.getArgument(0));

        EncounterCommandService service = new EncounterCommandService(encounterStore, charStore, rng, registry);

        Encounter created = service.createEncounter("Ambush");
        assertThat(MDC.get("encounterId")).isNull();
        assertThat(registry.counter(EncounterCommandService.METRIC_ENCOUNTER_CREATED).count()).isEqualTo(1.0);

        AtomicReference<String> observedEncounterId = new AtomicReference<>();
        when(encounterStore.findFreshById(created.getId())).thenAnswer(inv -> {
            observedEncounterId.set(MDC.get("encounterId"));
            return Optional.of(created);
        });

        service.addParticipant(new AddParticipantCommand(created.getId(), "goblin-1", CombatantType.LAIR_ACTION, "Goblin", 1));
        assertThat(observedEncounterId.get()).isEqualTo(created.getId());
        assertThat(MDC.get("encounterId")).isNull();

        service.startEncounter(new StartEncounterCommand(created.getId(), Map.of("goblin-1", 12)));
        assertThat(registry.counter(EncounterCommandService.METRIC_ENCOUNTER_STARTED).count()).isEqualTo(1.0);

        service.nextTurn(created.getId());
        assertThat(registry.counter(EncounterCommandService.METRIC_ENCOUNTER_TURN_ADVANCED).count()).isEqualTo(1.0);

        service.endEncounter(created.getId());
        assertThat(registry.counter(EncounterCommandService.METRIC_ENCOUNTER_COMPLETED).count()).isEqualTo(1.0);
        assertThat(registry.timer(EncounterCommandService.METRIC_ENCOUNTER_TIME, "operation", "end", "outcome", "success").count()).isEqualTo(1L);
    }

    @Test
    @SuppressWarnings("unchecked")
    void prodLogbackProfileEmitsStructuredJsonWithMdcAttributes() throws Exception {
        String rawXml = new ClassPathResource("logback-spring.xml").getContentAsString(StandardCharsets.UTF_8);
        Matcher prodProfileMatcher = Pattern.compile(
            "<springProfile\\s+name=\"prod\">(.*?)</springProfile>",
            Pattern.DOTALL
        ).matcher(rawXml);
        assertThat(prodProfileMatcher.find()).as("logback-spring.xml must define a 'prod' springProfile").isTrue();

        String prodConfigXml = "<configuration>" + prodProfileMatcher.group(1) + "</configuration>";

        LoggerContext loggerContext = new LoggerContext();
        try {
            JoranConfigurator configurator = new JoranConfigurator();
            configurator.setContext(loggerContext);
            configurator.doConfigure(new ByteArrayInputStream(prodConfigXml.getBytes(StandardCharsets.UTF_8)));

            Logger rootLogger = loggerContext.getLogger(Logger.ROOT_LOGGER_NAME);
            ConsoleAppender<ILoggingEvent> consoleAppender = (ConsoleAppender<ILoggingEvent>) rootLogger.getAppender("CONSOLE");
            assertThat(consoleAppender).isNotNull();

            MDC.put("correlationId", "corr-json-99");
            MDC.put("encounterId", "enc-json-1");
            MDC.put("characterId", "char-json-2");
            try {
                LoggingEvent event = new LoggingEvent(
                    ObservabilityMetricsAndLoggingTest.class.getName(),
                    loggerContext.getLogger("com.themis.engine.application.combat.CombatCommandService"),
                    Level.INFO,
                    "Combat attack resolved",
                    null,
                    null
                );
                event.setMDCPropertyMap(Map.of(
                    "correlationId", MDC.get("correlationId"),
                    "encounterId", MDC.get("encounterId"),
                    "characterId", MDC.get("characterId")
                ));

                byte[] encoded = consoleAppender.getEncoder().encode(event);
                String jsonLine = new String(encoded, StandardCharsets.UTF_8).trim();
                JsonNode node = objectMapper.readTree(jsonLine);

                assertThat(node.get("severity").asText()).isEqualTo("INFO");
                assertThat(node.get("service").asText()).isEqualTo("themis-engine");
                assertThat(node.get("correlationId").asText()).isEqualTo("corr-json-99");
                assertThat(node.get("encounterId").asText()).isEqualTo("enc-json-1");
                assertThat(node.get("characterId").asText()).isEqualTo("char-json-2");
                assertThat(node.get("message").asText()).isEqualTo("Combat attack resolved");
                assertThat(node.get("exportable")).isNull();
            } finally {
                MDC.remove("correlationId");
                MDC.remove("encounterId");
                MDC.remove("characterId");
            }
        } finally {
            loggerContext.stop();
        }
    }

    @Test
    void globalExceptionHandlerReusesActiveMdcCorrelationIdOn500() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        MDC.put("correlationId", "corr-test-123");
        try {
            var response = handler.handleGenericException(new RuntimeException("boom"));
            assertThat(response.getStatusCode().value()).isEqualTo(500);
            assertThat(response.getBody()).isNotNull();
            assertThat(response.getBody().details()).containsExactly("correlationId=corr-test-123");
        } finally {
            MDC.remove("correlationId");
        }
    }
}

package com.themis.engine.infrastructure;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.themis.engine.domain.Modifier;
import com.themis.engine.domain.SourceType;
import com.themis.engine.domain.StatType;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that Flyway upgrades from V5 to V10 migrate legacy string modifier sources
 * in V6 without corrupting already-structured sources or existing encounter/character rows,
 * and creates V9 lookup indexes plus V10 domain audit event tables and indexes.
 */
class FlywayMigrationDataTest {

    private static final String JDBC_URL =
        "jdbc:h2:mem:flyway_v6_migration_test;MODE=PostgreSQL;DB_CLOSE_DELAY=-1";
    private static final String USER = "sa";
    private static final String PASSWORD = "";

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void migratesLegacyModifierSourcesFromV5ThroughV8AndPreservesExistingRows() throws Exception {
        try {
            // 1. Migrate schema up to V5
            Flyway v5Flyway = Flyway.configure()
                .dataSource(JDBC_URL, USER, PASSWORD)
                .locations("classpath:db/migration")
                .target("5")
                .load();
            v5Flyway.migrate();

            // 2. Seed pre-V6 character, item, condition, weapon, and encounter rows
            try (Connection conn = DriverManager.getConnection(JDBC_URL, USER, PASSWORD);
                 Statement stmt = conn.createStatement()) {

                stmt.execute("""
                    INSERT INTO characters (
                        id, name, level,
                        base_str, base_dex, base_con, base_int, base_wis, base_cha,
                        base_hit_points, base_attack_bonus, base_fortitude, base_reflex, base_will,
                        current_damage, standard_used, move_used, swift_used
                    ) VALUES (
                        'legacy-hero', 'Valeros', 3,
                        16, 14, 14, 10, 10, 10,
                        24, 3, 3, 1, 1,
                        2, FALSE, FALSE, FALSE
                    )
                    """);

                stmt.execute("""
                    INSERT INTO character_equipped_items (character_id, item_id, name, modifiers_json)
                    VALUES (
                        'legacy-hero',
                        'ring-legacy',
                        'Ring of Protection +1',
                        '{"ARMOR_CLASS":[{"value":1,"type":"DEFLECTION","source":"Ring of Protection"}]}'
                    )
                    """);

                stmt.execute("""
                    INSERT INTO character_equipped_items (character_id, item_id, name, modifiers_json)
                    VALUES (
                        'legacy-hero',
                        'cloak-structured',
                        'Cloak of Resistance +1',
                        '{"FORTITUDE":[{"value":1,"type":"RESISTANCE","source":{"id":"custom-id","name":"Already Structured","type":"ITEM"}}]}'
                    )
                    """);

                stmt.execute("""
                    INSERT INTO character_active_conditions (character_id, condition_id, name, modifiers_json, duration_rounds, stacking_group)
                    VALUES (
                        'legacy-hero',
                        'cond-fear',
                        'Shaken',
                        '{"WILL":[{"value":-2,"type":"UNTYPED","source":"Fear Aura"}]}',
                        3,
                        'fear'
                    )
                    """);

                stmt.execute("""
                    INSERT INTO character_equipped_weapons (character_id, weapon_id, name, modifiers_json, damage_roll, critical_threat_min, critical_multiplier, type)
                    VALUES (
                        'legacy-hero',
                        'wpn-longsword',
                        'Masterwork Longsword',
                        '{"ATTACK_ROLL":[{"value":1,"type":"ENHANCEMENT","source":"Masterwork Longsword"}]}',
                        '1d8',
                        19,
                        2,
                        'MELEE'
                    )
                    """);

                stmt.execute("""
                    INSERT INTO encounters (id, name, status, current_round, active_participant_index)
                    VALUES ('legacy-enc', 'Goblin Ambush', 'ACTIVE', 1, 0)
                    """);

                stmt.execute("""
                    INSERT INTO encounter_participants (encounter_id, combatant_id, combatant_type, name, initiative_roll, initiative_total, dexterity_modifier, sort_order)
                    VALUES ('legacy-enc', 'legacy-hero', 'CHARACTER', 'Valeros', 15, 17, 2, 0)
                    """);
            }

            // 3. Upgrade through V6, V7, V8, V9, V10
            Flyway fullFlyway = Flyway.configure()
                .dataSource(JDBC_URL, USER, PASSWORD)
                .locations("classpath:db/migration")
                .load();
            fullFlyway.migrate();

            assertThat(fullFlyway.info().current().getVersion().getVersion()).isEqualTo("10");

            // 4. Verify V6 JSON migration, V7 armor table, and V8 default versions
            try (Connection conn = DriverManager.getConnection(JDBC_URL, USER, PASSWORD)) {
                assertMigratedSource(
                    conn,
                    "SELECT modifiers_json FROM character_equipped_items WHERE character_id = 'legacy-hero' AND item_id = 'ring-legacy'",
                    StatType.ARMOR_CLASS,
                    "Ring of Protection",
                    "Ring of Protection",
                    SourceType.GENERIC
                );

                assertMigratedSource(
                    conn,
                    "SELECT modifiers_json FROM character_equipped_items WHERE character_id = 'legacy-hero' AND item_id = 'cloak-structured'",
                    StatType.FORTITUDE,
                    "custom-id",
                    "Already Structured",
                    SourceType.ITEM
                );

                assertMigratedSource(
                    conn,
                    "SELECT modifiers_json FROM character_active_conditions WHERE character_id = 'legacy-hero' AND condition_id = 'cond-fear'",
                    StatType.WILL,
                    "Fear Aura",
                    "Fear Aura",
                    SourceType.GENERIC
                );

                assertMigratedSource(
                    conn,
                    "SELECT modifiers_json FROM character_equipped_weapons WHERE character_id = 'legacy-hero' AND weapon_id = 'wpn-longsword'",
                    StatType.ATTACK_ROLL,
                    "Masterwork Longsword",
                    "Masterwork Longsword",
                    SourceType.GENERIC
                );

                try (Statement stmt = conn.createStatement()) {
                    try (ResultSet rs = stmt.executeQuery("SELECT version FROM characters WHERE id = 'legacy-hero'")) {
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getLong("version")).isZero();
                    }
                    try (ResultSet rs = stmt.executeQuery("SELECT version FROM encounters WHERE id = 'legacy-enc'")) {
                        assertThat(rs.next()).isTrue();
                        assertThat(rs.getLong("version")).isZero();
                    }

                    // V7 character_equipped_armors table exists and accepts rows linked to legacy-hero
                    stmt.execute("""
                        INSERT INTO character_equipped_armors (character_id, armor_id, name, modifiers_json, max_dexterity_bonus)
                        VALUES (
                            'legacy-hero',
                            'chain-shirt',
                            'Chain Shirt',
                            '{"ARMOR_CLASS":[{"value":4,"type":"ARMOR","source":{"id":"chain-shirt","name":"Chain Shirt","type":"ITEM"}}]}',
                            4
                        )
                        """);

                    // V9 encounter lookup indexes & V10 domain audit event indexes exist
                    try (ResultSet rs = stmt.executeQuery("""
                        SELECT LOWER(INDEX_NAME) AS idx_name
                        FROM INFORMATION_SCHEMA.INDEXES
                        WHERE LOWER(INDEX_NAME) IN (
                            'idx_encounter_participants_combatant',
                            'idx_encounters_status',
                            'idx_domain_audit_events_encounter',
                            'idx_domain_audit_events_character',
                            'idx_domain_audit_events_target_character'
                        )
                        """)) {
                        java.util.Set<String> foundIndexes = new java.util.HashSet<>();
                        while (rs.next()) {
                            foundIndexes.add(rs.getString("idx_name"));
                        }
                        assertThat(foundIndexes).containsExactlyInAnyOrder(
                            "idx_encounter_participants_combatant",
                            "idx_encounters_status",
                            "idx_domain_audit_events_encounter",
                            "idx_domain_audit_events_character",
                            "idx_domain_audit_events_target_character"
                        );
                    }
                }
            }
        } finally {
            try (Connection conn = DriverManager.getConnection(JDBC_URL, USER, PASSWORD);
                 Statement stmt = conn.createStatement()) {
                stmt.execute("DROP ALL OBJECTS");
            }
        }
    }

    private void assertMigratedSource(
        Connection conn,
        String sql,
        StatType expectedStat,
        String expectedSourceId,
        String expectedSourceName,
        SourceType expectedSourceType
    ) throws Exception {
        try (PreparedStatement stmt = conn.prepareStatement(sql);
             ResultSet rs = stmt.executeQuery()) {
            assertThat(rs.next()).isTrue();
            String json = rs.getString(1);
            Map<StatType, List<Modifier>> parsed = objectMapper.readValue(json, new TypeReference<>() {});
            assertThat(parsed).containsKey(expectedStat);
            assertThat(parsed.get(expectedStat)).singleElement().satisfies(mod -> {
                assertThat(mod.source().id()).isEqualTo(expectedSourceId);
                assertThat(mod.source().name()).isEqualTo(expectedSourceName);
                assertThat(mod.source().type()).isEqualTo(expectedSourceType);
            });
        }
    }
}

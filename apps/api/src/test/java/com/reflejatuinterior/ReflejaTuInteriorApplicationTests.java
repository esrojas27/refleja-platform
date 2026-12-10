package com.reflejatuinterior;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

class ReflejaTuInteriorApplicationTests extends PostgreSqlIntegrationTestSupport {

    private static final List<String> MIGRATION_VERSIONS =
            List.of("202608240151", "202608240337", "20260909010000", "20260912010000", "20260913020000",
                    "20260914010000", "20260914030000", "20260914050000", "20260915010000", "20260920010000",
                    "20260920020000", "20260921010000", "20260921020000", "20260924010000",
                    "20260924020000", "20261019010000", "20261019020000", "20261020010000", "20261022010000",
                    "20261022020000", "20261023010000", "20261023020000", "20261025010000", "20261025020000",
                    "20261025030000", "20261109010000", "20261117010000", "20261117020000", "20261123010000", "20261125010000", "20261125020000", "20261125030000", "20261129010000", "20261130010000", "20261201010000", "20261201020000", "20261209010000");

    private static final List<String> BUSINESS_TABLES = List.of(
            "activity_answer_images",
            "activity_assignments",
            "activity_evaluation_answers",
            "activity_evaluation_questions",
            "activity_evaluation_responses",
            "activity_evaluations",
            "activity_form_response_revisions",
            "activity_notifications",
            "activity_reminder_deliveries",
            "enrollment_changes",
            "enrollments",
            "membership_roles",
            "organization_memberships",
            "organizations",
            "participant_files",
            "program_activities",
            "program_deletions",
            "program_modules",
            "program_participant_disc_profile_revisions",
            "program_participant_disc_profiles",
            "program_sessions",
            "program_templates",
            "programs",
            "questionnaire_templates",
            "session_closure_acknowledgements",
            "session_schedule_history",
            "session_schedule_notifications",
            "session_schedules",
            "user_invitations",
            "users",
            "whatsapp_reminder_events",
            "whatsapp_reminder_recipients",
            "whatsapp_reminder_rounds");

    @Autowired
    Environment environment;

    @Test
    void migratesAnEmptyPostgreSql18DatabaseAndValidatesTheJpaModel() {
        Integer databaseMajorVersion = jdbcTemplate.queryForObject(
                "select current_setting('server_version_num')::integer / 10000",
                Integer.class);
        String runtimeRole = jdbcTemplate.queryForObject("select current_user", String.class);
        List<String> successfulMigrations = migratorJdbcTemplate().queryForList(
                "select version from rti.flyway_schema_history "
                        + "where success and version is not null order by installed_rank",
                String.class);
        List<String> businessTables = jdbcTemplate.queryForList(
                "select table_name from information_schema.tables "
                        + "where table_schema = 'rti' and table_name <> 'flyway_schema_history' "
                        + "order by table_name",
                String.class);
        Integer uuidIdentifierCount = jdbcTemplate.queryForObject(
                "select count(*) from information_schema.columns "
                        + "where table_schema = 'rti' and column_name = 'id' "
                        + "and data_type = 'uuid'",
                Integer.class);
        Integer symbolicStatusCount = jdbcTemplate.queryForObject(
                "select count(*) from information_schema.columns "
                        + "where table_schema = 'rti' and column_name in ('status', 'role', 'invited_role') "
                        + "and data_type = 'character varying'",
                Integer.class);
        Boolean runtimeHasSchemaUsage = jdbcTemplate.queryForObject(
                "select has_schema_privilege(current_user, 'rti', 'USAGE')",
                Boolean.class);
        Boolean runtimeHasSchemaCreate = jdbcTemplate.queryForObject(
                "select has_schema_privilege(current_user, 'rti', 'CREATE')",
                Boolean.class);
        Integer migratorOwnedTableCount = jdbcTemplate.queryForObject(
                "select count(*) from pg_tables where schemaname = 'rti' "
                        + "and tablename in ('activity_answer_images', 'activity_assignments', 'activity_evaluation_answers', "
                        + "'activity_evaluation_questions', 'activity_evaluation_responses', 'activity_evaluations', "
                        + "'activity_notifications', 'enrollment_changes', 'enrollments', 'membership_roles', "
                        + "'organization_memberships', 'organizations', 'participant_files', 'program_activities', 'program_modules', "
                        + "'program_participant_disc_profile_revisions', 'program_participant_disc_profiles', 'program_sessions', "
                        + "'program_templates', 'programs', 'questionnaire_templates', 'activity_form_response_revisions', 'session_closure_acknowledgements', 'session_schedule_history', 'session_schedule_notifications', 'session_schedules', 'user_invitations', 'users') "
                        + "and tableowner = 'rti_migrator'",
                Integer.class);

        assertThat(databaseMajorVersion).isEqualTo(18);
        assertThat(runtimeRole).isEqualTo("rti_app");
        assertThat(successfulMigrations).containsExactlyElementsOf(MIGRATION_VERSIONS);
        assertThat(businessTables).containsExactlyElementsOf(BUSINESS_TABLES);
        assertThat(uuidIdentifierCount).isEqualTo(27);
        assertThat(symbolicStatusCount).isEqualTo(10);
        assertThat(runtimeHasSchemaUsage).isTrue();
        assertThat(runtimeHasSchemaCreate).isFalse();
        assertThat(migratorOwnedTableCount).isEqualTo(28);
        assertThat(environment.getProperty("spring.flyway.default-schema")).isEqualTo("rti");
        assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        assertThat(environment.getProperty("spring.jpa.open-in-view", Boolean.class)).isFalse();
    }
}

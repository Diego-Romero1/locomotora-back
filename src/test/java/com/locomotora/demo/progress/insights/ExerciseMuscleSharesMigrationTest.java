package com.locomotora.demo.progress.insights;

import static org.assertj.core.api.Assertions.assertThat;

import com.locomotora.demo.routine.dto.ExerciseGroups;
import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** V30 sobre un Postgres real: que musculos suma cada ejercicio. */
@Testcontainers
class ExerciseMuscleSharesMigrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    private static JdbcTemplate jdbc;

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    @Test
    void everyExerciseWithSetsHasExactlyOneMainMuscle() {
        assertThat(jdbc.queryForList(
                """
                SELECT e.name FROM exercises e
                LEFT JOIN exercise_muscle_shares s ON s.exercise_id = e.id AND s.share = 1
                WHERE e.created_by_user_id IS NULL AND e.primary_muscle_group IS NOT NULL
                  AND (e.is_core OR e.exercise_type NOT IN ('STRETCHING', 'CARDIO'))
                GROUP BY e.id, e.name HAVING count(s.muscle) <> 1
                """, String.class)).isEmpty();
        assertThat(jdbc.queryForList("SELECT DISTINCT muscle FROM exercise_muscle_shares", String.class))
                .isSubsetOf(ExerciseGroups.MUSCLES);
        // Los estiramientos y el cardio no suman series, tampoco por la regla de respaldo de la vista.
        assertThat(jdbc.queryForObject(
                """
                SELECT count(*) FROM exercise_volume_muscles v JOIN exercises e ON e.id = v.exercise_id
                WHERE e.exercise_type IN ('STRETCHING', 'CARDIO') AND NOT e.is_core
                """, Integer.class)).isZero();
    }

    @Test
    void reviewedExercisesCountTheRightMuscles() {
        assertThat(shares("Press de banca plano")).isEqualTo(Map.of("Pecho", 1.0, "Tríceps", 0.5, "Hombros", 0.5));
        assertThat(shares("Sentadilla trasera")).isEqualTo(Map.of("Cuádriceps", 1.0, "Glúteos", 0.5));
        assertThat(shares("Remo con barra")).isEqualTo(Map.of("Espalda", 1.0, "Bíceps", 0.5));
        assertThat(shares("Peso muerto rumano"))
                .isEqualTo(Map.of("Isquiotibiales", 1.0, "Glúteos", 0.5, "Lumbares", 0.5));
        // Sin revisar: la regla quita pantorrillas e isquiotibiales de la sentadilla.
        assertThat(shares("Sentadilla con mancuernas")).isEqualTo(Map.of("Cuádriceps", 1.0, "Glúteos", 0.5));
        assertThat(shares("Remo inclinado con mancuernas")).isEqualTo(Map.of("Espalda", 1.0, "Bíceps", 0.5));
    }

    /** La semana de la propuesta: antes hombros daba 23 series y pantorrillas 13,5. */
    @Test
    void aTemplateWeekGivesTheProposedSets() {
        Map<String, Double> week = new HashMap<>();
        jdbc.query(
                """
                SELECT v.muscle, sum(re.sets * v.share) AS sets
                FROM routines r
                JOIN routine_days d ON d.routine_id = r.id
                JOIN routine_exercises re ON re.routine_day_id = d.id
                JOIN exercise_volume_muscles v ON v.exercise_id = re.exercise_id
                WHERE r.title = 'Torso / Pierna · Intermedio · 4 días' AND r.source = 'TEMPLATE' AND r.is_active
                GROUP BY v.muscle
                """,
                rs -> {
                    week.put(rs.getString("muscle"), rs.getDouble("sets"));
                });
        assertThat(week).containsExactlyInAnyOrderEntriesOf(Map.ofEntries(
                Map.entry("Hombros", 15.0), Map.entry("Espalda", 14.5), Map.entry("Glúteos", 14.0),
                Map.entry("Cuádriceps", 13.0), Map.entry("Tríceps", 13.0), Map.entry("Bíceps", 12.5),
                Map.entry("Isquiotibiales", 12.0), Map.entry("Pecho", 11.5), Map.entry("Pantorrillas", 6.0),
                Map.entry("Abdomen", 3.0), Map.entry("Lumbares", 2.0), Map.entry("Antebrazos", 1.5)));
    }

    @Test
    void ownExercisesCountOnlyTheirMainMuscle() {
        UUID user = jdbc.queryForObject(
                "INSERT INTO users (email, password_hash, name) VALUES ('muscles@test.local', 'x', 'Prueba') RETURNING id",
                UUID.class);
        UUID own = jdbc.queryForObject(
                "INSERT INTO exercises (name, primary_muscle_group, created_by_user_id) VALUES ('Mi press', 'Pecho', ?) RETURNING id",
                UUID.class, user);
        UUID unknown = jdbc.queryForObject(
                "INSERT INTO exercises (name, created_by_user_id) VALUES ('Sin datos', ?) RETURNING id", UUID.class, user);

        assertThat(sharesOf(own)).isEqualTo(Map.of("Pecho", 1.0));
        assertThat(sharesOf(unknown)).isEmpty();
    }

    private static Map<String, Double> shares(String name) {
        List<UUID> ids = jdbc.queryForList(
                "SELECT id FROM exercises WHERE name = ? AND created_by_user_id IS NULL", UUID.class, name);
        assertThat(ids).as(name).hasSize(1);
        return sharesOf(ids.get(0));
    }

    private static Map<String, Double> sharesOf(UUID exerciseId) {
        Map<String, Double> result = new HashMap<>();
        jdbc.query("SELECT muscle, share FROM exercise_volume_muscles WHERE exercise_id = ?", rs -> {
            result.put(rs.getString("muscle"), rs.getObject("share", BigDecimal.class).doubleValue());
        }, exerciseId);
        return result;
    }
}

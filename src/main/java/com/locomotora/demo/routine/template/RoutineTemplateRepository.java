package com.locomotora.demo.routine.template;

import com.locomotora.demo.common.JsonCodes;
import com.locomotora.demo.routine.template.RoutineTemplate.Day;
import com.locomotora.demo.routine.template.RoutineTemplate.Item;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RoutineTemplateRepository {
    private static final String EXERCISE_COLUMNS = """
            e.id AS exercise_id, e.name, e.equipment, e.primary_muscle_group, e.difficulty, e.exercise_type,
            e.stress_zones::text AS stress_zones, e.measure""";

    private final JdbcTemplate jdbcTemplate;

    public RoutineTemplateRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** Todas las plantillas activas con sus dias, en dos consultas sin importar cuantas sean. */
    public List<RoutineTemplate> findAll() {
        return load("", new Object[0]);
    }

    public RoutineTemplate find(UUID id) {
        return load(" AND r.id = ?", new Object[] {id}).stream().findFirst().orElse(null);
    }

    private List<RoutineTemplate> load(String filter, Object[] args) {
        List<RoutineTemplate> headers = jdbcTemplate.query(
                """
                SELECT r.id, r.template_key, r.title, r.description, r.objective, r.difficulty, r.routine_split,
                       r.template_place, r.template_focus, r.category_id, rc.name AS category_name
                FROM routines r
                LEFT JOIN routine_categories rc ON rc.id = r.category_id
                WHERE r.user_id IS NULL AND r.source = 'TEMPLATE' AND r.is_active = true%s
                ORDER BY r.days_per_week,
                         CASE r.difficulty WHEN 'BEGINNER' THEN 0 WHEN 'INTERMEDIATE' THEN 1 ELSE 2 END, r.title
                """.formatted(filter),
                (rs, rowNum) -> new RoutineTemplate(
                        rs.getObject("id", UUID.class),
                        rs.getString("template_key"),
                        rs.getString("title"),
                        rs.getString("description"),
                        rs.getString("objective"),
                        rs.getString("difficulty"),
                        rs.getString("routine_split"),
                        rs.getString("template_place"),
                        rs.getString("template_focus"),
                        rs.getObject("category_id", UUID.class),
                        rs.getString("category_name"),
                        List.of()),
                args);

        Map<UUID, Map<UUID, Day>> days = new HashMap<>();
        jdbcTemplate.query(
                """
                SELECT r.id AS routine_id, d.id AS day_id, d.day_index, d.title AS day_title, d.focus,
                       re.id AS item_id, re.sets, re.reps_min, re.reps_max, re.target_reps, re.rest_seconds, re.notes,
                       %s
                FROM routines r
                JOIN routine_days d ON d.routine_id = r.id
                JOIN routine_exercises re ON re.routine_day_id = d.id
                JOIN exercises e ON e.id = re.exercise_id
                WHERE r.user_id IS NULL AND r.source = 'TEMPLATE' AND r.is_active = true%s
                ORDER BY r.id, d.day_index, re.position
                """.formatted(EXERCISE_COLUMNS, filter),
                rs -> {
                    UUID dayId = rs.getObject("day_id", UUID.class);
                    Day day = days.computeIfAbsent(rs.getObject("routine_id", UUID.class), id -> new LinkedHashMap<>())
                            .get(dayId);
                    if (day == null) {
                        day = new Day(dayId, rs.getInt("day_index"), rs.getString("day_title"), rs.getString("focus"),
                                new ArrayList<>());
                        days.get(rs.getObject("routine_id", UUID.class)).put(dayId, day);
                    }
                    day.items().add(new Item(
                            rs.getObject("item_id", UUID.class),
                            mapExercise(rs),
                            rs.getInt("sets"),
                            (Integer) rs.getObject("reps_min"),
                            (Integer) rs.getObject("reps_max"),
                            (Integer) rs.getObject("target_reps"),
                            rs.getInt("rest_seconds"),
                            rs.getString("notes")));
                },
                args);
        return headers.stream()
                .map(header -> header.withDays(List.copyOf(days.getOrDefault(header.id(), Map.of()).values())))
                .toList();
    }

    /** Ejercicios globales por nombre: los candidatos para reemplazar. */
    public Map<String, TemplateExercise> findExercisesByName(Collection<String> names) {
        Map<String, TemplateExercise> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT " + EXERCISE_COLUMNS + """

                 FROM exercises e
                WHERE e.created_by_user_id IS NULL AND e.is_active AND e.name = ANY (?)
                """,
                rs -> {
                    result.put(rs.getString("name"), mapExercise(rs));
                },
                (Object) names.toArray(String[]::new));
        return result;
    }

    public Map<String, String> findInstructions(Collection<String> exerciseIds) {
        Map<String, String> result = new HashMap<>();
        jdbcTemplate.query(
                "SELECT id::text AS id, instructions FROM exercises WHERE id::text = ANY (?)",
                rs -> {
                    result.put(rs.getString("id"), rs.getString("instructions"));
                },
                (Object) exerciseIds.toArray(String[]::new));
        return result;
    }

    /** Copia propia del usuario, tal como quedo adaptada. */
    public UUID insertCopy(RoutineTemplate template, UUID userId) {
        UUID routineId = jdbcTemplate.queryForObject(
                """
                INSERT INTO routines (user_id, title, description, objective, source, difficulty,
                                      estimated_duration_minutes, days_per_week, is_active, category_id, routine_split)
                VALUES (?, ?, ?, ?, 'TEMPLATE', ?, ?, ?, true, ?, ?)
                RETURNING id
                """,
                UUID.class,
                userId, template.title(), template.description(), template.objective(), template.difficulty(),
                template.roundedMinutes(), template.days().size(), template.categoryId(), template.split());
        for (Day day : template.days()) {
            UUID dayId = jdbcTemplate.queryForObject(
                    "INSERT INTO routine_days (routine_id, day_index, title, focus) VALUES (?, ?, ?, ?) RETURNING id",
                    UUID.class, routineId, day.index(), day.title(), day.focus());
            List<Object[]> rows = new ArrayList<>();
            for (Item item : day.items()) {
                rows.add(new Object[] {dayId, UUID.fromString(item.exercise().id()), rows.size() + 1, item.sets(),
                        item.repsMin(), item.repsMax(), item.targetReps(), item.restSeconds(), item.notes()});
            }
            jdbcTemplate.batchUpdate(
                    """
                    INSERT INTO routine_exercises
                        (routine_day_id, exercise_id, position, sets, reps_min, reps_max, target_reps, rest_seconds, notes)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    rows);
        }
        return routineId;
    }

    /** Perfil tal como esta guardado; null si el usuario todavia no tiene. */
    public StoredProfile findProfile(UUID userId) {
        return jdbcTemplate.query(
                """
                SELECT up.experience_level, up.training_days_per_week, up.session_duration_minutes, up.birth_date,
                       up.health_flags::text AS health_flags, up.training_location, up.training_focus,
                       (SELECT string_agg(ue.equipment_name, ',') FROM user_equipment ue
                        WHERE ue.user_id = up.user_id) AS equipment,
                       (SELECT ug.goal_type FROM user_goals ug WHERE ug.user_id = up.user_id
                        ORDER BY ug.priority, ug.created_at DESC LIMIT 1) AS goal_type,
                       (SELECT pref.preferred_training_style FROM user_preferences pref WHERE pref.user_id = up.user_id
                        ORDER BY pref.created_at DESC LIMIT 1) AS preferred_training_style,
                       (SELECT string_agg(ul.limitation_type, ',') FROM user_limitations ul
                        WHERE ul.user_id = up.user_id AND ul.limitation_type <> 'OTHER') AS injured_zones
                FROM user_profiles up
                WHERE up.user_id = ?
                """,
                (rs, rowNum) -> new StoredProfile(
                        rs.getString("goal_type"),
                        rs.getString("experience_level"),
                        (Integer) rs.getObject("training_days_per_week"),
                        (Integer) rs.getObject("session_duration_minutes"),
                        rs.getString("preferred_training_style"),
                        rs.getString("training_focus"),
                        rs.getString("equipment"),
                        rs.getString("training_location"),
                        rs.getString("injured_zones"),
                        rs.getObject("birth_date", LocalDate.class),
                        JsonCodes.parse(rs.getString("health_flags"))),
                userId).stream().findFirst().orElse(null);
    }

    public record StoredProfile(String goal, String level, Integer daysPerWeek, Integer sessionMinutes, String style,
                                String focus, String equipment, String location, String injuredZones, LocalDate birthDate,
                                List<String> healthFlags) {
    }

    private static TemplateExercise mapExercise(ResultSet rs) throws SQLException {
        List<String> zones = JsonCodes.parse(rs.getString("stress_zones"));
        return new TemplateExercise(
                rs.getObject("exercise_id", UUID.class).toString(),
                rs.getString("name"),
                rs.getString("equipment"),
                rs.getString("primary_muscle_group"),
                rs.getString("difficulty"),
                rs.getString("exercise_type"),
                zones == null ? List.of() : zones,
                rs.getString("measure"));
    }
}

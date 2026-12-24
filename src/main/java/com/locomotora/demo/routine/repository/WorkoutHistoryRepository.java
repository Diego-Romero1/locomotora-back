package com.locomotora.demo.routine.repository;

import com.locomotora.demo.progress.insights.TrainingInsights;
import com.locomotora.demo.progress.insights.TrainingInsights.MuscleShare;
import com.locomotora.demo.progress.insights.TrainingInsights.SetInput;
import com.locomotora.demo.routine.dto.HistoryDtos.ExercisePoint;
import com.locomotora.demo.routine.dto.HistoryDtos.MuscleEffort;
import com.locomotora.demo.routine.dto.HistoryDtos.PeriodTotals;
import com.locomotora.demo.routine.dto.HistoryDtos.SessionEnergy;
import com.locomotora.demo.routine.dto.HistoryDtos.SessionListItem;
import com.locomotora.demo.routine.dto.HistoryDtos.TrainedExercise;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Lecturas y correcciones del historial de entrenamientos. */
@Repository
public class WorkoutHistoryRepository {
    /** Fuerza estimada de una serie (Epley; con 1 rep, el peso). Igual que en la app. */
    public static final String E1RM = "(CASE WHEN wel.reps = 1 THEN wel.weight_kg ELSE wel.weight_kg * (1 + wel.reps / 30.0) END)";
    /** Series que cuentan para records y fuerza estimada. */
    public static final String MEASURABLE = "wel.completed AND wel.weight_kg > 0 AND wel.reps > 0";

    private static final String SESSION_COLUMNS = """
            ws.id, ws.kind, ws.routine_id,
            COALESCE(ws.routine_title, r.title) AS routine_title,
            COALESCE(ws.day_title, rd.title) AS day_title,
            ws.started_at, ws.completed_at, ws.perceived_exertion, ws.notes,
            ws.planned_sets, ws.energy_kcal, ws.energy_work_kcal, ws.body_weight_kg, ws.body_weight_estimated,
            ws.energy_personalized, ws.energy_model_version,
            (SELECT count(*) FROM workout_exercise_logs wel
              WHERE wel.workout_session_id = ws.id AND wel.completed) AS completed_sets,
            (SELECT count(DISTINCT (wel.exercise_id, COALESCE(wel.exercise_position, 0))) FROM workout_exercise_logs wel
              WHERE wel.workout_session_id = ws.id AND wel.completed) AS exercise_count,
            (SELECT COALESCE(sum(wel.reps * wel.weight_kg), 0) FROM workout_exercise_logs wel
              WHERE wel.workout_session_id = ws.id AND wel.completed) AS volume
            """;

    private final JdbcTemplate jdbcTemplate;

    public WorkoutHistoryRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record SessionRow(SessionListItem item, String notes, Instant completedAt, SessionEnergy energy) {
    }

    /** Pagina de sesiones (sin registros sueltos), de la mas nueva a la mas vieja. */
    public List<SessionRow> findSessions(UUID userId, Instant beforeAt, UUID beforeId, int limit) {
        String cursorFilter = beforeAt == null ? "" : "AND (ws.completed_at, ws.id) < (?, ?)";
        Object[] args = beforeAt == null
                ? new Object[] {userId, limit}
                : new Object[] {userId, Timestamp.from(beforeAt), beforeId, limit};
        return jdbcTemplate.query(
                "SELECT " + SESSION_COLUMNS + """
                FROM workout_sessions ws
                LEFT JOIN routines r ON r.id = ws.routine_id
                LEFT JOIN routine_days rd ON rd.id = ws.routine_day_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.kind <> 'QUICK_LOG'
                """ + cursorFilter + """
                 ORDER BY ws.completed_at DESC, ws.id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> mapSession(rs, 0),
                args
        );
    }

    public Optional<SessionRow> findSession(UUID sessionId, UUID userId) {
        return jdbcTemplate.query(
                "SELECT " + SESSION_COLUMNS + """
                FROM workout_sessions ws
                LEFT JOIN routines r ON r.id = ws.routine_id
                LEFT JOIN routine_days rd ON rd.id = ws.routine_day_id
                WHERE ws.id = ? AND ws.user_id = ? AND ws.status = 'COMPLETED'
                """,
                (rs, rowNum) -> mapSession(rs, 0),
                sessionId,
                userId
        ).stream().findFirst();
    }

    /**
     * Cuantos ejercicios de cada sesion superaron su mejor fuerza estimada previa.
     * La primera vez que se hace un ejercicio no cuenta como record.
     */
    public Map<UUID, Integer> countRecords(UUID userId, Collection<UUID> sessionIds) {
        Map<UUID, Integer> result = new HashMap<>();
        if (sessionIds.isEmpty()) {
            return result;
        }
        jdbcTemplate.query(
                connection -> {
                    var statement = connection.prepareStatement(
                            """
                            SELECT b.session_id, count(*) AS records
                            FROM (
                                SELECT wel.workout_session_id AS session_id, wel.exercise_id, ws.completed_at,
                                       max(%1$s) AS best
                                FROM workout_exercise_logs wel
                                JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                                WHERE ws.id = ANY (?) AND %2$s AND wel.reps <= %3$d
                                GROUP BY wel.workout_session_id, wel.exercise_id, ws.completed_at
                            ) b
                            JOIN LATERAL (
                                SELECT max(%1$s) AS prior
                                FROM workout_exercise_logs wel
                                JOIN workout_sessions ps ON ps.id = wel.workout_session_id
                                WHERE ps.user_id = ? AND ps.status = 'COMPLETED' AND wel.exercise_id = b.exercise_id
                                  AND %2$s AND ps.completed_at < b.completed_at
                            ) p ON true
                            WHERE p.prior IS NOT NULL AND b.best > p.prior + 0.05
                            GROUP BY b.session_id
                            """.formatted(E1RM, MEASURABLE, TrainingInsights.MAX_RECORD_REPS));
                    statement.setArray(1, connection.createArrayOf("uuid", sessionIds.toArray()));
                    statement.setObject(2, userId);
                    return statement;
                },
                rs -> {
                    result.put(rs.getObject("session_id", UUID.class), rs.getInt("records"));
                }
        );
        return result;
    }

    public record LogRow(
            UUID id,
            UUID exerciseId,
            String exerciseName,
            String primaryMuscleGroup,
            UUID routineExerciseId,
            int position,
            int setNumber,
            Integer reps,
            BigDecimal weightKg,
            boolean completed,
            String notes,
            Integer targetRepsMin,
            Integer targetRepsMax,
            BigDecimal targetWeightKg,
            Integer restSeconds,
            BigDecimal energyKcal,
            Instant completedAt,
            String measure
    ) {
    }

    public List<LogRow> findLogs(UUID sessionId) {
        return jdbcTemplate.query(
                """
                SELECT wel.id, wel.exercise_id, e.name, e.primary_muscle_group, wel.routine_exercise_id,
                       wel.exercise_position, wel.set_number, wel.reps, wel.weight_kg, wel.completed, wel.notes,
                       wel.target_reps_min, wel.target_reps_max, wel.target_weight_kg, wel.rest_seconds,
                       wel.energy_kcal, wel.completed_at, e.measure
                FROM workout_exercise_logs wel
                JOIN exercises e ON e.id = wel.exercise_id
                WHERE wel.workout_session_id = ?
                ORDER BY COALESCE(wel.exercise_position, 0), wel.created_at, wel.set_number
                """,
                (rs, rowNum) -> {
                    Timestamp completedAt = rs.getTimestamp("completed_at");
                    return new LogRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("exercise_id", UUID.class),
                        rs.getString("name"),
                        rs.getString("primary_muscle_group"),
                        rs.getObject("routine_exercise_id", UUID.class),
                        rs.getInt("exercise_position"),
                        rs.getInt("set_number"),
                        (Integer) rs.getObject("reps"),
                        rs.getBigDecimal("weight_kg"),
                        rs.getBoolean("completed"),
                        rs.getString("notes"),
                        (Integer) rs.getObject("target_reps_min"),
                        (Integer) rs.getObject("target_reps_max"),
                        rs.getBigDecimal("target_weight_kg"),
                        (Integer) rs.getObject("rest_seconds"),
                        rs.getBigDecimal("energy_kcal"),
                        completedAt == null ? null : completedAt.toInstant(),
                        rs.getString("measure")
                    );
                },
                sessionId
        );
    }

    /** Musculos que suma cada ejercicio (vista exercise_volume_muscles), el principal primero. */
    public Map<UUID, List<MuscleShare>> findMuscleShares(Collection<UUID> exerciseIds) {
        Map<UUID, List<MuscleShare>> result = new HashMap<>();
        if (exerciseIds.isEmpty()) {
            return result;
        }
        jdbcTemplate.query(
                connection -> {
                    var statement = connection.prepareStatement(
                            """
                            SELECT exercise_id, muscle, share FROM exercise_volume_muscles
                            WHERE exercise_id = ANY (?) ORDER BY exercise_id, share DESC, muscle
                            """);
                    statement.setArray(1, connection.createArrayOf("uuid", exerciseIds.toArray()));
                    return statement;
                },
                rs -> {
                    result.computeIfAbsent(rs.getObject("exercise_id", UUID.class), key -> new ArrayList<>())
                            .add(new MuscleShare(rs.getString("muscle"), rs.getDouble("share")));
                }
        );
        return result;
    }

    /** Series de la vez anterior de cada ejercicio de la sesion: la ultima sesion previa en la que aparece. */
    public Map<UUID, List<SetInput>> findPreviousSets(UUID userId, UUID sessionId) {
        Map<UUID, List<SetInput>> result = new HashMap<>();
        jdbcTemplate.query(
                """
                WITH previous AS (
                    SELECT DISTINCT ON (wel.exercise_id) wel.exercise_id, ps.id AS session_id
                    FROM workout_exercise_logs wel
                    JOIN workout_sessions ps ON ps.id = wel.workout_session_id
                    WHERE ps.user_id = ? AND ps.status = 'COMPLETED' AND wel.completed
                      AND ps.completed_at < (SELECT completed_at FROM workout_sessions WHERE id = ?)
                      AND wel.exercise_id IN (SELECT exercise_id FROM workout_exercise_logs WHERE workout_session_id = ?)
                    ORDER BY wel.exercise_id, ps.completed_at DESC
                )
                SELECT p.exercise_id, wel.reps, wel.weight_kg
                FROM previous p
                JOIN workout_exercise_logs wel
                  ON wel.workout_session_id = p.session_id AND wel.exercise_id = p.exercise_id AND wel.completed
                ORDER BY p.exercise_id, wel.exercise_position NULLS FIRST, wel.set_number
                """,
                rs -> {
                    result.computeIfAbsent(rs.getObject("exercise_id", UUID.class), key -> new ArrayList<>())
                            .add(mapSet(rs));
                },
                userId,
                sessionId,
                sessionId
        );
        return result;
    }

    /** Mejor fuerza estimada de cada ejercicio en las sesiones anteriores a esta. */
    public Map<UUID, BigDecimal> findPriorBest(UUID userId, UUID sessionId) {
        Map<UUID, BigDecimal> result = new HashMap<>();
        jdbcTemplate.query(
                """
                SELECT wel.exercise_id, max(%1$s) AS best
                FROM workout_exercise_logs wel
                JOIN workout_sessions ps ON ps.id = wel.workout_session_id
                WHERE ps.user_id = ? AND ps.status = 'COMPLETED' AND %2$s
                  AND ps.completed_at < (SELECT completed_at FROM workout_sessions WHERE id = ?)
                  AND wel.exercise_id IN (SELECT exercise_id FROM workout_exercise_logs WHERE workout_session_id = ?)
                GROUP BY wel.exercise_id
                """.formatted(E1RM, MEASURABLE),
                rs -> {
                    result.put(rs.getObject("exercise_id", UUID.class), rs.getBigDecimal("best"));
                },
                userId,
                sessionId,
                sessionId
        );
        return result;
    }

    public void updateSessionInfo(UUID sessionId, Integer perceivedExertion, String notes) {
        jdbcTemplate.update(
                "UPDATE workout_sessions SET perceived_exertion = ?, notes = ?, updated_at = now() WHERE id = ?",
                perceivedExertion,
                notes,
                sessionId
        );
    }

    /** Actualiza una serie de la sesion. Devuelve false si la serie no es de esa sesion. */
    public boolean updateSet(UUID sessionId, UUID setId, Integer reps, BigDecimal weightKg) {
        return jdbcTemplate.update(
                "UPDATE workout_exercise_logs SET reps = ?, weight_kg = ? WHERE id = ? AND workout_session_id = ?",
                reps,
                weightKg,
                setId,
                sessionId
        ) == 1;
    }

    public boolean deleteSet(UUID sessionId, UUID setId) {
        return jdbcTemplate.update(
                "DELETE FROM workout_exercise_logs WHERE id = ? AND workout_session_id = ?",
                setId,
                sessionId
        ) == 1;
    }

    public int countCompletedSets(UUID sessionId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM workout_exercise_logs WHERE workout_session_id = ? AND completed",
                Integer.class,
                sessionId
        );
        return count == null ? 0 : count;
    }

    public boolean deleteSession(UUID sessionId, UUID userId) {
        return jdbcTemplate.update("DELETE FROM workout_sessions WHERE id = ? AND user_id = ?", sessionId, userId) == 1;
    }

    /** Ejercicios con al menos una serie hecha, del ultimo entrenado al mas viejo. */
    public List<TrainedExercise> findTrainedExercises(UUID userId) {
        return jdbcTemplate.query(
                """
                SELECT e.id, e.name, e.primary_muscle_group,
                       count(DISTINCT ws.id) AS sessions,
                       max(ws.completed_at) AS last_completed_at,
                       max(%1$s) FILTER (WHERE %2$s) AS best
                FROM workout_exercise_logs wel
                JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                JOIN exercises e ON e.id = wel.exercise_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND wel.completed
                GROUP BY e.id, e.name, e.primary_muscle_group
                ORDER BY max(ws.completed_at) DESC
                """.formatted(E1RM, MEASURABLE),
                (rs, rowNum) -> {
                    BigDecimal best = rs.getBigDecimal("best");
                    return new TrainedExercise(
                            rs.getObject("id", UUID.class).toString(),
                            rs.getString("name"),
                            rs.getString("primary_muscle_group"),
                            rs.getInt("sessions"),
                            rs.getTimestamp("last_completed_at").toInstant().toString(),
                            best == null ? null : best.setScale(1, java.math.RoundingMode.HALF_UP)
                    );
                },
                userId
        );
    }

    public record ExerciseInfo(UUID id, String name, String primaryMuscleGroup) {
    }

    public Optional<ExerciseInfo> findExercise(UUID exerciseId) {
        return jdbcTemplate.query(
                "SELECT id, name, primary_muscle_group FROM exercises WHERE id = ?",
                (rs, rowNum) -> new ExerciseInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("name"),
                        rs.getString("primary_muscle_group")
                ),
                exerciseId
        ).stream().findFirst();
    }

    /**
     * Las ultimas {@code limit} sesiones con este ejercicio, de la mas vieja a la mas nueva.
     * Por sesion: la serie de mayor fuerza estimada y el volumen del ejercicio.
     */
    public List<ExercisePoint> findExercisePoints(UUID userId, UUID exerciseId, int limit) {
        return jdbcTemplate.query(
                """
                SELECT * FROM (
                    SELECT DISTINCT ON (ws.id)
                           ws.id AS session_id, ws.completed_at,
                           wel.weight_kg AS best_weight, wel.reps AS best_reps,
                           CASE WHEN %2$s THEN %1$s END AS e1rm,
                           sum(wel.reps * wel.weight_kg) FILTER (WHERE wel.completed) OVER (PARTITION BY ws.id) AS volume,
                           count(*) FILTER (WHERE wel.completed) OVER (PARTITION BY ws.id) AS set_count,
                           sum(wel.energy_kcal) FILTER (WHERE wel.completed) OVER (PARTITION BY ws.id) AS energy
                    FROM workout_exercise_logs wel
                    JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                    WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND wel.exercise_id = ? AND wel.completed
                    ORDER BY ws.id, (CASE WHEN %2$s THEN %1$s END) DESC NULLS LAST, wel.reps DESC NULLS LAST
                ) per_session
                ORDER BY completed_at DESC
                LIMIT ?
                """.formatted(E1RM, MEASURABLE),
                (rs, rowNum) -> {
                    BigDecimal e1rm = rs.getBigDecimal("e1rm");
                    BigDecimal volume = rs.getBigDecimal("volume");
                    return new ExercisePoint(
                            rs.getObject("session_id", UUID.class).toString(),
                            rs.getTimestamp("completed_at").toInstant().toString(),
                            rs.getBigDecimal("best_weight"),
                            (Integer) rs.getObject("best_reps"),
                            e1rm == null ? null : e1rm.setScale(1, java.math.RoundingMode.HALF_UP),
                            volume == null ? BigDecimal.ZERO : volume,
                            rs.getInt("set_count"),
                            rs.getBigDecimal("energy")
                    );
                },
                userId,
                exerciseId,
                limit
        ).reversed();
    }

    /** Records de todo el historial del ejercicio: mejor fuerza estimada, mas peso y mas volumen en una sesion. */
    public com.locomotora.demo.routine.dto.HistoryDtos.ExerciseRecords findExerciseRecords(UUID userId, UUID exerciseId) {
        var bestE1rm = jdbcTemplate.query(
                """
                SELECT %1$s AS value, wel.weight_kg, wel.reps, ws.completed_at, ws.id
                FROM workout_exercise_logs wel
                JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND wel.exercise_id = ? AND %2$s
                ORDER BY value DESC, ws.completed_at
                LIMIT 1
                """.formatted(E1RM, MEASURABLE),
                (rs, rowNum) -> mapRecord(rs, 1),
                userId,
                exerciseId
        ).stream().findFirst().orElse(null);
        var heaviest = jdbcTemplate.query(
                """
                SELECT wel.weight_kg AS value, wel.weight_kg, wel.reps, ws.completed_at, ws.id
                FROM workout_exercise_logs wel
                JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND wel.exercise_id = ? AND %s
                ORDER BY wel.weight_kg DESC, wel.reps DESC, ws.completed_at
                LIMIT 1
                """.formatted(MEASURABLE),
                (rs, rowNum) -> mapRecord(rs, 2),
                userId,
                exerciseId
        ).stream().findFirst().orElse(null);
        var mostVolume = jdbcTemplate.query(
                """
                SELECT sum(wel.reps * wel.weight_kg) AS value, NULL::numeric AS weight_kg, NULL::int AS reps,
                       ws.completed_at, ws.id
                FROM workout_exercise_logs wel
                JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND wel.exercise_id = ? AND %s
                GROUP BY ws.id, ws.completed_at
                ORDER BY value DESC, ws.completed_at
                LIMIT 1
                """.formatted(MEASURABLE),
                (rs, rowNum) -> mapRecord(rs, 2),
                userId,
                exerciseId
        ).stream().findFirst().orElse(null);
        return new com.locomotora.demo.routine.dto.HistoryDtos.ExerciseRecords(bestE1rm, heaviest, mostVolume);
    }

    private com.locomotora.demo.routine.dto.HistoryDtos.RecordValue mapRecord(ResultSet rs, int scale) throws SQLException {
        return new com.locomotora.demo.routine.dto.HistoryDtos.RecordValue(
                rs.getBigDecimal("value").setScale(scale, java.math.RoundingMode.HALF_UP),
                rs.getBigDecimal("weight_kg"),
                (Integer) rs.getObject("reps"),
                rs.getTimestamp("completed_at").toInstant().toString(),
                rs.getObject("id", UUID.class).toString()
        );
    }

    public record WeekRow(
            LocalDate weekStart,
            int sessions,
            int trainedDays,
            int completedSets,
            BigDecimal volume,
            BigDecimal energy,
            long activeSeconds
    ) {
    }

    /** Totales por semana (lunes a domingo en {@code zoneId}) desde {@code since}, sin registros sueltos. */
    public List<WeekRow> findWeeklyTotals(UUID userId, String zoneId, Instant since) {
        return jdbcTemplate.query(
                """
                SELECT date_trunc('week', ws.completed_at AT TIME ZONE ?)::date AS week_start,
                       count(*) AS sessions,
                       count(DISTINCT (ws.completed_at AT TIME ZONE ?)::date) AS trained_days,
                       COALESCE(sum(l.completed_sets), 0) AS completed_sets,
                       COALESCE(sum(l.volume), 0) AS volume,
                       COALESCE(sum(l.energy), 0) AS energy,
                       COALESCE(sum(GREATEST(0, extract(epoch FROM ws.completed_at - ws.started_at))), 0)::bigint
                           AS active_seconds
                FROM workout_sessions ws
                LEFT JOIN LATERAL (
                    SELECT count(*) AS completed_sets, sum(wel.reps * wel.weight_kg) AS volume,
                           sum(wel.energy_kcal) AS energy
                    FROM workout_exercise_logs wel
                    WHERE wel.workout_session_id = ws.id AND wel.completed
                ) l ON true
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.kind <> 'QUICK_LOG' AND ws.completed_at >= ?
                GROUP BY 1
                ORDER BY 1
                """,
                (rs, rowNum) -> new WeekRow(
                        rs.getObject("week_start", LocalDate.class),
                        rs.getInt("sessions"),
                        rs.getInt("trained_days"),
                        rs.getInt("completed_sets"),
                        rs.getBigDecimal("volume"),
                        rs.getBigDecimal("energy"),
                        rs.getLong("active_seconds")
                ),
                PostgresZones.resolve(jdbcTemplate, zoneId),
                PostgresZones.resolve(jdbcTemplate, zoneId),
                userId,
                Timestamp.from(since)
        );
    }

    /** Kcal y series por grupo muscular principal desde {@code since}, de mayor a menor gasto. */
    public List<MuscleEffort> findMuscleEffort(UUID userId, Instant since) {
        return findMuscleEffort(userId, since, null);
    }

    /** Lo mismo, entre {@code since} (incluido) y {@code until} (excluido; null = sin limite). */
    public List<MuscleEffort> findMuscleEffort(UUID userId, Instant since, Instant until) {
        return jdbcTemplate.query(
                """
                SELECT COALESCE(NULLIF(e.primary_muscle_group, ''), 'Otros') AS muscle_group,
                       COALESCE(sum(wel.energy_kcal), 0) AS energy,
                       count(*) AS completed_sets
                FROM workout_exercise_logs wel
                JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                JOIN exercises e ON e.id = wel.exercise_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.kind <> 'QUICK_LOG' AND wel.completed
                  AND ws.completed_at >= ? AND (?::timestamptz IS NULL OR ws.completed_at < ?::timestamptz)
                GROUP BY 1
                ORDER BY energy DESC, completed_sets DESC, muscle_group
                """,
                (rs, rowNum) -> new MuscleEffort(
                        rs.getString("muscle_group"),
                        rs.getBigDecimal("energy"),
                        rs.getInt("completed_sets")
                ),
                userId,
                Timestamp.from(since),
                until == null ? null : Timestamp.from(until),
                until == null ? null : Timestamp.from(until)
        );
    }

    /** Sesiones (con sus series agregadas) entre {@code from} incluido y {@code to} excluido. */
    private static final String PERIOD_SESSIONS = """
            FROM workout_sessions ws
            LEFT JOIN LATERAL (
                SELECT count(*) AS completed_sets, sum(wel.reps * wel.weight_kg) AS volume, sum(wel.energy_kcal) AS energy
                FROM workout_exercise_logs wel
                WHERE wel.workout_session_id = ws.id AND wel.completed
            ) l ON true
            WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.kind <> 'QUICK_LOG'
              AND ws.completed_at >= ? AND ws.completed_at < ?
            """;

    private static final String PERIOD_TOTALS = """
            count(*) AS sessions,
            count(DISTINCT (ws.completed_at AT TIME ZONE ?)::date) AS trained_days,
            COALESCE(sum(l.completed_sets), 0) AS completed_sets,
            COALESCE(sum(l.volume), 0) AS volume,
            COALESCE(sum(l.energy), 0) AS energy,
            COALESCE(sum(GREATEST(0, extract(epoch FROM ws.completed_at - ws.started_at))), 0)::bigint AS active_seconds,
            count(*) FILTER (WHERE ws.planned_sets IS NOT NULL AND l.completed_sets < ws.planned_sets) AS partial_sessions
            """;

    public PeriodTotals findPeriodTotals(UUID userId, String zoneId, Instant from, Instant to) {
        String zone = PostgresZones.resolve(jdbcTemplate, zoneId);
        return jdbcTemplate.queryForObject(
                "SELECT " + PERIOD_TOTALS + PERIOD_SESSIONS,
                (rs, rowNum) -> new PeriodTotals(
                        rs.getInt("sessions"),
                        rs.getInt("trained_days"),
                        rs.getInt("completed_sets"),
                        rs.getBigDecimal("volume"),
                        rs.getBigDecimal("energy"),
                        rs.getLong("active_seconds"),
                        rs.getInt("partial_sessions")
                ),
                zone,
                userId,
                Timestamp.from(from),
                Timestamp.from(to)
        );
    }

    public record BucketRow(LocalDate start, PeriodTotals totals) {
    }

    /** Totales por dia, semana o mes ({@code unit} de date_trunc) en la zona pedida. */
    public List<BucketRow> findPeriodBuckets(UUID userId, String zoneId, Instant from, Instant to, String unit) {
        if (!List.of("day", "week", "month").contains(unit)) {
            throw new IllegalArgumentException("unit");
        }
        String zone = PostgresZones.resolve(jdbcTemplate, zoneId);
        return jdbcTemplate.query(
                "SELECT date_trunc('" + unit + "', ws.completed_at AT TIME ZONE ?)::date AS bucket, " + PERIOD_TOTALS
                        + PERIOD_SESSIONS + " GROUP BY 1 ORDER BY 1",
                (rs, rowNum) -> new BucketRow(rs.getObject("bucket", LocalDate.class), new PeriodTotals(
                        rs.getInt("sessions"),
                        rs.getInt("trained_days"),
                        rs.getInt("completed_sets"),
                        rs.getBigDecimal("volume"),
                        rs.getBigDecimal("energy"),
                        rs.getLong("active_seconds"),
                        rs.getInt("partial_sessions")
                )),
                zone,
                zone,
                userId,
                Timestamp.from(from),
                Timestamp.from(to)
        );
    }

    /** Las sesiones mas recientes del periodo (sin registros sueltos). */
    public List<SessionRow> findSessionsBetween(UUID userId, Instant from, Instant to, int limit) {
        return jdbcTemplate.query(
                "SELECT " + SESSION_COLUMNS + """
                FROM workout_sessions ws
                LEFT JOIN routines r ON r.id = ws.routine_id
                LEFT JOIN routine_days rd ON rd.id = ws.routine_day_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.kind <> 'QUICK_LOG'
                  AND ws.completed_at >= ? AND ws.completed_at < ?
                ORDER BY ws.completed_at DESC, ws.id DESC
                LIMIT ?
                """,
                (rs, rowNum) -> mapSession(rs, 0),
                userId,
                Timestamp.from(from),
                Timestamp.from(to),
                limit
        );
    }

    /** Una sesion del periodo con sus totales, para sumar solo las elegidas. */
    public record PeriodWorkoutRow(
            UUID sessionId, String routineTitle, String dayTitle, LocalDate day, int completedSets,
            BigDecimal volumeKg, BigDecimal energyKcal, long activeSeconds, boolean partial) {
    }

    /** Sesiones del periodo (sin registros sueltos), de la mas vieja a la mas nueva. */
    public List<PeriodWorkoutRow> findPeriodWorkouts(UUID userId, String zoneId, Instant from, Instant to) {
        String zone = PostgresZones.resolve(jdbcTemplate, zoneId);
        return jdbcTemplate.query(
                """
                SELECT ws.id,
                       COALESCE(ws.routine_title, (SELECT r.title FROM routines r WHERE r.id = ws.routine_id)) AS routine_title,
                       COALESCE(ws.day_title, (SELECT rd.title FROM routine_days rd WHERE rd.id = ws.routine_day_id)) AS day_title,
                       (ws.completed_at AT TIME ZONE ?)::date AS day,
                       l.completed_sets,
                       COALESCE(l.volume, 0) AS volume,
                       COALESCE(l.energy, 0) AS energy,
                       COALESCE(GREATEST(0, extract(epoch FROM ws.completed_at - ws.started_at)), 0) AS active_seconds,
                       COALESCE(l.completed_sets < ws.planned_sets, false) AS partial
                """ + PERIOD_SESSIONS + " ORDER BY ws.completed_at, ws.id",
                (rs, rowNum) -> new PeriodWorkoutRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("routine_title"),
                        rs.getString("day_title"),
                        rs.getObject("day", LocalDate.class),
                        rs.getInt("completed_sets"),
                        rs.getBigDecimal("volume"),
                        rs.getBigDecimal("energy"),
                        rs.getLong("active_seconds"),
                        rs.getBoolean("partial")
                ),
                zone,
                userId,
                Timestamp.from(from),
                Timestamp.from(to)
        );
    }

    public record PeriodSetRow(UUID exerciseId, String exerciseName, UUID sessionId, SetInput set) {
    }

    /** Todas las series hechas del periodo (sin registros sueltos), de la sesion mas vieja a la mas nueva. */
    public List<PeriodSetRow> findPeriodSets(UUID userId, Instant from, Instant to) {
        return jdbcTemplate.query(
                """
                SELECT wel.exercise_id, e.name, ws.id AS session_id, wel.reps, wel.weight_kg
                FROM workout_sessions ws
                JOIN workout_exercise_logs wel ON wel.workout_session_id = ws.id AND wel.completed
                JOIN exercises e ON e.id = wel.exercise_id
                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.kind <> 'QUICK_LOG'
                  AND ws.completed_at >= ? AND ws.completed_at < ?
                ORDER BY ws.completed_at, ws.id, wel.exercise_position NULLS FIRST, wel.set_number
                """,
                (rs, rowNum) -> new PeriodSetRow(
                        rs.getObject("exercise_id", UUID.class),
                        rs.getString("name"),
                        rs.getObject("session_id", UUID.class),
                        mapSet(rs)
                ),
                userId,
                Timestamp.from(from),
                Timestamp.from(to)
        );
    }

    /**
     * Series de la mejor sesion de cada ejercicio antes de {@code before}: la de mas peso; a igual peso, la de mas
     * repeticiones con ese peso; a igual todo, la mas reciente.
     */
    public Map<UUID, List<SetInput>> findBestSessionSetsBefore(UUID userId, Collection<UUID> exerciseIds, Instant before) {
        Map<UUID, List<SetInput>> result = new HashMap<>();
        if (exerciseIds.isEmpty()) {
            return result;
        }
        jdbcTemplate.query(
                connection -> {
                    var statement = connection.prepareStatement(
                            """
                            WITH sets AS (
                                SELECT wel.exercise_id, ws.id AS session_id, ws.completed_at, wel.reps,
                                       COALESCE(wel.weight_kg, 0) AS weight,
                                       max(COALESCE(wel.weight_kg, 0)) OVER (PARTITION BY wel.exercise_id, ws.id) AS top
                                FROM workout_exercise_logs wel
                                JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                                WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.completed_at < ?
                                  AND wel.exercise_id = ANY (?) AND wel.completed AND wel.reps > 0
                            ), best AS (
                                SELECT DISTINCT ON (exercise_id) exercise_id, session_id
                                FROM sets
                                WHERE weight = top
                                GROUP BY exercise_id, session_id, completed_at, top
                                ORDER BY exercise_id, top DESC, sum(reps) DESC, completed_at DESC
                            )
                            SELECT b.exercise_id, wel.reps, wel.weight_kg
                            FROM best b
                            JOIN workout_exercise_logs wel
                              ON wel.workout_session_id = b.session_id AND wel.exercise_id = b.exercise_id AND wel.completed
                            ORDER BY b.exercise_id, wel.exercise_position NULLS FIRST, wel.set_number
                            """);
                    statement.setObject(1, userId);
                    statement.setTimestamp(2, Timestamp.from(before));
                    statement.setArray(3, connection.createArrayOf("uuid", exerciseIds.toArray()));
                    return statement;
                },
                rs -> {
                    result.computeIfAbsent(rs.getObject("exercise_id", UUID.class), key -> new ArrayList<>())
                            .add(mapSet(rs));
                }
        );
        return result;
    }

    /** Mejor fuerza estimada de cada ejercicio antes de {@code before}. */
    public Map<UUID, BigDecimal> findBestBefore(UUID userId, Collection<UUID> exerciseIds, Instant before) {
        Map<UUID, BigDecimal> result = new HashMap<>();
        if (exerciseIds.isEmpty()) {
            return result;
        }
        jdbcTemplate.query(
                connection -> {
                    var statement = connection.prepareStatement(
                            """
                            SELECT wel.exercise_id, max(%1$s) AS best
                            FROM workout_exercise_logs wel
                            JOIN workout_sessions ws ON ws.id = wel.workout_session_id
                            WHERE ws.user_id = ? AND ws.status = 'COMPLETED' AND ws.completed_at < ?
                              AND wel.exercise_id = ANY (?) AND %2$s
                            GROUP BY wel.exercise_id
                            """.formatted(E1RM, MEASURABLE));
                    statement.setObject(1, userId);
                    statement.setTimestamp(2, Timestamp.from(before));
                    statement.setArray(3, connection.createArrayOf("uuid", exerciseIds.toArray()));
                    return statement;
                },
                rs -> {
                    result.put(rs.getObject("exercise_id", UUID.class), rs.getBigDecimal("best"));
                }
        );
        return result;
    }

    public Optional<Instant> findFirstWorkoutAt(UUID userId) {
        Timestamp first = jdbcTemplate.queryForObject(
                "SELECT min(completed_at) FROM workout_sessions "
                        + "WHERE user_id = ? AND status = 'COMPLETED' AND kind <> 'QUICK_LOG'",
                Timestamp.class,
                userId
        );
        return Optional.ofNullable(first).map(Timestamp::toInstant);
    }

    private static SetInput mapSet(ResultSet rs) throws SQLException {
        BigDecimal weight = rs.getBigDecimal("weight_kg");
        return new SetInput(weight == null ? null : weight.doubleValue(), (Integer) rs.getObject("reps"), null);
    }

    private SessionRow mapSession(ResultSet rs, int recordCount) throws SQLException {
        UUID routineId = rs.getObject("routine_id", UUID.class);
        Timestamp startedAt = rs.getTimestamp("started_at");
        Timestamp completedAt = rs.getTimestamp("completed_at");
        long duration = startedAt == null || completedAt == null
                ? 0
                : Math.max(0, (completedAt.getTime() - startedAt.getTime()) / 1000);
        SessionListItem item = new SessionListItem(
                rs.getObject("id", UUID.class).toString(),
                rs.getString("kind"),
                routineId == null ? null : routineId.toString(),
                rs.getString("routine_title"),
                rs.getString("day_title"),
                startedAt == null ? null : startedAt.toInstant().toString(),
                completedAt == null ? null : completedAt.toInstant().toString(),
                duration,
                rs.getInt("completed_sets"),
                rs.getInt("exercise_count"),
                rs.getBigDecimal("volume"),
                (Integer) rs.getObject("perceived_exertion"),
                recordCount,
                (Integer) rs.getObject("planned_sets"),
                rs.getBigDecimal("energy_kcal")
        );
        Integer modelVersion = (Integer) rs.getObject("energy_model_version");
        SessionEnergy energy = modelVersion == null || rs.getBigDecimal("energy_kcal") == null ? null : new SessionEnergy(
                rs.getBigDecimal("energy_kcal"),
                rs.getBigDecimal("energy_work_kcal"),
                rs.getBigDecimal("body_weight_kg"),
                rs.getBoolean("body_weight_estimated"),
                rs.getBoolean("energy_personalized"),
                modelVersion);
        return new SessionRow(item, rs.getString("notes"), completedAt == null ? null : completedAt.toInstant(), energy);
    }
}

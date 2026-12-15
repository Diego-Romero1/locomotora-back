package com.locomotora.demo.ai.repository;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Consejos del coach del dia (V28). Uno por usuario, fecha y tipo. */
@Repository
public class CoachTipRepository {
    private final JdbcTemplate jdbcTemplate;

    public CoachTipRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** El consejo ya generado (JSON), si hay. */
    public Optional<String> findContent(UUID userId, LocalDate date, String kind) {
        List<String> rows = jdbcTemplate.query(
                "SELECT content::text FROM coach_daily_tips WHERE user_id = ? AND tip_date = ? AND kind = ? AND content IS NOT NULL",
                (rs, rowNum) -> rs.getString(1),
                userId,
                date,
                kind);
        return rows.stream().findFirst();
    }

    /** Consejo guardado con el dia de rutina para el que se escribio (D5: antes de entrenar). */
    public record StoredTip(UUID routineDayId, String content) {
    }

    public Optional<StoredTip> findTip(UUID userId, LocalDate date, String kind) {
        List<StoredTip> rows = jdbcTemplate.query(
                "SELECT routine_day_id, content::text FROM coach_daily_tips WHERE user_id = ? AND tip_date = ? AND kind = ? AND content IS NOT NULL",
                (rs, rowNum) -> new StoredTip(rs.getObject("routine_day_id", UUID.class), rs.getString("content")),
                userId,
                date,
                kind);
        return rows.stream().findFirst();
    }

    /**
     * Reserva el intento de generar: true si no habia fila, o si el ultimo intento fallo hace mas de
     * {@code retryAfter}. Asi dos pedidos juntos no llaman dos veces a la IA, y un fallo no se reintenta en cada
     * apertura de la app.
     */
    public boolean claimAttempt(UUID userId, LocalDate date, String kind, UUID routineDayId, Duration retryAfter) {
        List<Integer> claimed = jdbcTemplate.query(
                """
                INSERT INTO coach_daily_tips (user_id, tip_date, kind, routine_day_id)
                VALUES (?, ?, ?, ?)
                ON CONFLICT (user_id, tip_date, kind) DO UPDATE
                    SET attempted_at = now(), routine_day_id = EXCLUDED.routine_day_id
                    WHERE coach_daily_tips.content IS NULL
                      AND coach_daily_tips.attempted_at < now() - make_interval(secs => ?)
                RETURNING 1
                """,
                (rs, rowNum) -> rs.getInt(1),
                userId,
                date,
                kind,
                routineDayId,
                retryAfter.toSeconds());
        return !claimed.isEmpty();
    }

    public void saveContent(UUID userId, LocalDate date, String kind, String contentJson, String model) {
        jdbcTemplate.update(
                """
                UPDATE coach_daily_tips SET content = CAST(? AS jsonb), model = ?
                WHERE user_id = ? AND tip_date = ? AND kind = ?
                """,
                contentJson,
                model,
                userId,
                date,
                kind);
    }
}

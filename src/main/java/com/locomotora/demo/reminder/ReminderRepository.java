package com.locomotora.demo.reminder;

import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Ajustes de recordatorios, telefonos con push y registro de envios (V29). */
@Repository
public class ReminderRepository {
    private final JdbcTemplate jdbcTemplate;

    public ReminderRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public record Settings(boolean enabled, LocalTime trainingTime, String timeZone) {
        public static final Settings DEFAULT = new Settings(true, LocalTime.of(19, 0), "UTC");
    }

    /** Usuario con recordatorios encendidos y al menos un telefono. */
    public record Candidate(UUID userId, LocalTime trainingTime, String timeZone) {
    }

    public Optional<Settings> findSettings(UUID userId) {
        return jdbcTemplate.query(
                "SELECT enabled, training_time, time_zone FROM reminder_settings WHERE user_id = ?",
                (rs, rowNum) -> new Settings(rs.getBoolean("enabled"), rs.getTime("training_time").toLocalTime(),
                        rs.getString("time_zone")),
                userId).stream().findFirst();
    }

    public void saveSettings(UUID userId, Settings settings) {
        jdbcTemplate.update(
                """
                INSERT INTO reminder_settings (user_id, enabled, training_time, time_zone, updated_at)
                VALUES (?, ?, ?, ?, now())
                ON CONFLICT (user_id) DO UPDATE SET enabled = EXCLUDED.enabled, training_time = EXCLUDED.training_time,
                    time_zone = EXCLUDED.time_zone, updated_at = now()
                """,
                userId,
                settings.enabled(),
                Time.valueOf(settings.trainingTime()),
                settings.timeZone());
    }

    /** Crea los ajustes por defecto si no hay y actualiza la zona horaria del telefono. */
    public void touchTimeZone(UUID userId, String timeZone) {
        jdbcTemplate.update(
                """
                INSERT INTO reminder_settings (user_id, time_zone) VALUES (?, ?)
                ON CONFLICT (user_id) DO UPDATE SET time_zone = EXCLUDED.time_zone
                """,
                userId,
                timeZone);
    }

    /** El token queda del usuario que lo registra (si el telefono cambio de cuenta, deja de avisarle al anterior). */
    public void saveDevice(UUID userId, String token, String platform) {
        jdbcTemplate.update(
                """
                INSERT INTO push_devices (token, user_id, platform) VALUES (?, ?, ?)
                ON CONFLICT (token) DO UPDATE SET user_id = EXCLUDED.user_id, platform = EXCLUDED.platform, last_seen_at = now()
                """,
                token,
                userId,
                platform);
    }

    public void deleteDevice(UUID userId, String token) {
        jdbcTemplate.update("DELETE FROM push_devices WHERE token = ? AND user_id = ?", token, userId);
    }

    /** Expo avisa que el token ya no existe (app desinstalada o permiso quitado). */
    public void deleteToken(String token) {
        jdbcTemplate.update("DELETE FROM push_devices WHERE token = ?", token);
    }

    public List<String> findTokens(UUID userId) {
        return jdbcTemplate.query("SELECT token FROM push_devices WHERE user_id = ? ORDER BY last_seen_at DESC LIMIT 5",
                (rs, rowNum) -> rs.getString(1), userId);
    }

    public List<Candidate> findCandidates() {
        return jdbcTemplate.query(
                """
                SELECT s.user_id, s.training_time, s.time_zone
                FROM reminder_settings s
                JOIN users u ON u.id = s.user_id
                WHERE s.enabled AND u.status = 'ACTIVE' AND EXISTS (SELECT 1 FROM push_devices d WHERE d.user_id = s.user_id)
                """,
                (rs, rowNum) -> new Candidate(rs.getObject("user_id", UUID.class), rs.getTime("training_time").toLocalTime(),
                        rs.getString("time_zone")));
    }

    public boolean alreadyHandled(UUID userId, LocalDate date) {
        Boolean exists = jdbcTemplate.queryForObject(
                "SELECT EXISTS (SELECT 1 FROM reminder_log WHERE user_id = ? AND reminder_date = ?)",
                Boolean.class, userId, date);
        return Boolean.TRUE.equals(exists);
    }

    /** Reserva el envio del dia: false si ya se envio (o se esta enviando). */
    public boolean claim(UUID userId, LocalDate date, UUID routineDayId) {
        return jdbcTemplate.update(
                """
                INSERT INTO reminder_log (user_id, reminder_date, routine_day_id) VALUES (?, ?, ?)
                ON CONFLICT DO NOTHING
                """,
                userId, date, routineDayId) == 1;
    }

    public void finish(UUID userId, LocalDate date, boolean sent, boolean withTip) {
        jdbcTemplate.update(
                "UPDATE reminder_log SET status = ?, with_tip = ? WHERE user_id = ? AND reminder_date = ?",
                sent ? "SENT" : "FAILED", withTip, userId, date);
    }
}

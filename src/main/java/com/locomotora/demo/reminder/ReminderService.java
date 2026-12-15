package com.locomotora.demo.reminder;

import com.locomotora.demo.ai.service.CoachTipService;
import com.locomotora.demo.common.ApiException;
import com.locomotora.demo.common.CurrentUser;
import com.locomotora.demo.common.TimeZones;
import com.locomotora.demo.reminder.ReminderRepository.Candidate;
import com.locomotora.demo.reminder.ReminderRepository.Settings;
import com.locomotora.demo.routine.dto.RoutineDayResponse;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.dto.TodayResponse;
import com.locomotora.demo.routine.service.CurrentRoutineService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/**
 * D5: recordatorio push "Hoy toca X · 19:00" que manda el servidor, aunque la app no se abra.
 *
 * <p>Sale unas 3 horas antes de la hora de entrenar (no antes de las 7; si entrena temprano, 1 hora antes),
 * solo si hoy toca un dia de la rutina (o quedo uno pendiente) y todavia no se hizo ni se salto. El consejo lo
 * escribe el Coach con IA segun el perfil y se prepara hasta 2 horas antes; si la IA no esta disponible o no hay
 * cupo, el aviso sale sin consejo (nunca con un texto fijo). Un aviso por dia como maximo.
 */
@Service
public class ReminderService {
    static final LocalTime EARLIEST = LocalTime.of(7, 0);
    static final Duration LEAD = Duration.ofHours(3);
    static final Duration MIN_LEAD = Duration.ofHours(1);
    static final Duration TIP_AHEAD = Duration.ofHours(2);
    private static final Pattern TOKEN = Pattern.compile("^Expo(nent)?PushToken\\[[A-Za-z0-9_\\-]{10,200}]$");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm");
    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);

    private final ReminderRepository repository;
    private final ExpoPushClient push;
    private final CurrentRoutineService currentRoutineService;
    private final CoachTipService coachTipService;
    private final AtomicBoolean running = new AtomicBoolean(false);

    public ReminderService(ReminderRepository repository, ExpoPushClient push, CurrentRoutineService currentRoutineService,
                           CoachTipService coachTipService) {
        this.repository = repository;
        this.push = push;
        this.currentRoutineService = currentRoutineService;
        this.coachTipService = coachTipService;
    }

    // ------------------------------------------------------------------ ajustes (app)

    public record SettingsResponse(boolean enabled, String trainingTime, String timeZone, String sendAt, boolean hasDevice) {
    }

    public record SettingsRequest(Boolean enabled, String trainingTime, String timeZone) {
    }

    public record DeviceRequest(String token, String platform, String timeZone) {
    }

    public SettingsResponse settings() {
        UUID userId = CurrentUser.id();
        return response(userId, repository.findSettings(userId).orElse(Settings.DEFAULT));
    }

    public SettingsResponse updateSettings(SettingsRequest request) {
        UUID userId = CurrentUser.id();
        Settings current = repository.findSettings(userId).orElse(Settings.DEFAULT);
        Settings next = new Settings(
                request.enabled() == null ? current.enabled() : request.enabled(),
                request.trainingTime() == null ? current.trainingTime() : parseTime(request.trainingTime()),
                request.timeZone() == null ? current.timeZone() : validZone(request.timeZone()));
        repository.saveSettings(userId, next);
        return response(userId, next);
    }

    public SettingsResponse registerDevice(DeviceRequest request) {
        UUID userId = CurrentUser.id();
        String token = request.token() == null ? "" : request.token().trim();
        if (!TOKEN.matcher(token).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid push token");
        }
        String platform = request.platform() == null ? null : request.platform().trim().toLowerCase(java.util.Locale.ROOT);
        repository.saveDevice(userId, token, platform == null || platform.length() > 20 ? null : platform);
        repository.touchTimeZone(userId, request.timeZone() == null ? "UTC" : validZone(request.timeZone()));
        return settings();
    }

    public void unregisterDevice(String token) {
        repository.deleteDevice(CurrentUser.id(), token == null ? "" : token.trim());
    }

    private SettingsResponse response(UUID userId, Settings settings) {
        return new SettingsResponse(settings.enabled(), settings.trainingTime().format(HOUR), settings.timeZone(),
                sendAt(settings.trainingTime()).format(HOUR), !repository.findTokens(userId).isEmpty());
    }

    private static LocalTime parseTime(String value) {
        try {
            LocalTime time = LocalTime.parse(value.trim());
            return time.withSecond(0).withNano(0);
        } catch (DateTimeParseException invalid) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "trainingTime must be HH:mm");
        }
    }

    private static String validZone(String value) {
        try {
            return ZoneId.of(value.trim()).getId();
        } catch (java.time.DateTimeException invalid) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown time zone");
        }
    }

    // ------------------------------------------------------------------ envio (servidor)

    /** Hora del aviso: 3 h antes de entrenar, no antes de las 7; si eso queda a menos de 1 h, 1 h antes. */
    static LocalTime sendAt(LocalTime trainingTime) {
        if (trainingTime.isBefore(LocalTime.MIDNIGHT.plus(MIN_LEAD))) {
            return LocalTime.MIDNIGHT;
        }
        LocalTime oneBefore = trainingTime.minus(MIN_LEAD);
        LocalTime threeBefore = trainingTime.isBefore(LocalTime.MIDNIGHT.plus(LEAD)) ? LocalTime.MIDNIGHT : trainingTime.minus(LEAD);
        LocalTime candidate = threeBefore.isBefore(EARLIEST) ? EARLIEST : threeBefore;
        return candidate.isAfter(oneBefore) ? oneBefore : candidate;
    }

    /** Desde cuando se prepara el consejo: 2 h antes del aviso (sin pasar a la vispera). */
    static LocalTime tipFrom(LocalTime sendAt) {
        return sendAt.isBefore(LocalTime.MIDNIGHT.plus(TIP_AHEAD)) ? LocalTime.MIDNIGHT : sendAt.minus(TIP_AHEAD);
    }

    /** Recorre a los usuarios con recordatorios. No corre dos veces a la vez. Devuelve cuantos avisos salieron. */
    public int tick(Instant now) {
        if (!running.compareAndSet(false, true)) {
            return 0;
        }
        int sent = 0;
        try {
            for (Candidate candidate : repository.findCandidates()) {
                try {
                    if (handle(candidate, now)) {
                        sent++;
                    }
                } catch (RuntimeException failure) {
                    log.warn("Reminder for a user failed: {}", failure.getMessage());
                }
            }
        } finally {
            running.set(false);
        }
        return sent;
    }

    boolean handle(Candidate candidate, Instant now) {
        ZoneId zone = TimeZones.parse(candidate.timeZone());
        ZonedDateTime local = now.atZone(zone);
        LocalDate date = local.toLocalDate();
        LocalTime time = local.toLocalTime();
        LocalTime training = candidate.trainingTime();
        LocalTime sendAt = sendAt(training);
        // Fuera de la ventana: muy temprano, o ya paso la hora de entrenar.
        if (time.isBefore(tipFrom(sendAt)) || !time.isBefore(training)
                || repository.alreadyHandled(candidate.userId(), date)) {
            return false;
        }
        Optional<RoutineResponse> routine = currentRoutineService.currentFor(candidate.userId(), zone, now);
        TodayResponse.Plan plan = routine.map(RoutineResponse::plan).orElse(null);
        if (plan == null || plan.suggestedDayId() == null) {
            return false; // sin dias fijos, descanso, hecho o saltado: no se avisa
        }
        RoutineResponse current = routine.get();
        RoutineDayResponse day = current.days().stream()
                .filter(item -> item.id().equals(plan.suggestedDayId()))
                .findFirst()
                .orElse(null);
        if (day == null) {
            return false;
        }
        boolean due = !time.isBefore(sendAt);
        // Antes de la hora del aviso solo se prepara el consejo; a la hora, se usa (o se intenta una vez).
        Optional<String> tip = coachTipService.preWorkoutTip(candidate.userId(), date, current, day, training, true);
        if (!due) {
            return false;
        }
        if (!repository.claim(candidate.userId(), date, UUID.fromString(day.id()))) {
            return false;
        }
        String name = day.title() == null || day.title().isBlank() ? current.title() : day.title().trim();
        String title = ("PENDING".equals(plan.status()) ? "Quedó pendiente " : "Hoy toca ") + name + " · " + training.format(HOUR);
        String body = tip.orElse(current.title() + " · " + day.exercises().size() + " ejercicios");
        ExpoPushClient.Result result = push.send(repository.findTokens(candidate.userId()), new ExpoPushClient.Message(
                title, body, Map.of("type", "workout-reminder", "date", date.toString(), "routineDayId", day.id())));
        result.invalid().forEach(repository::deleteToken);
        boolean delivered = !result.delivered().isEmpty();
        repository.finish(candidate.userId(), date, delivered, tip.isPresent());
        return delivered;
    }
}

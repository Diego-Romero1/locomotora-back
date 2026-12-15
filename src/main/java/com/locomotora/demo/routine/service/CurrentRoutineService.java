package com.locomotora.demo.routine.service;

import com.locomotora.demo.common.CurrentUser;
import com.locomotora.demo.common.TimeZones;
import com.locomotora.demo.routine.dto.TodayResponse;
import com.locomotora.demo.routine.dto.RoutineDayResponse;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.repository.RoutineWriteRepository;
import com.locomotora.demo.routine.repository.TrainingStatsRepository;
import com.locomotora.demo.routine.repository.TrainingStatsRepository.RoutineCandidate;
import com.locomotora.demo.routine.service.TrainingCalendar.DaySession;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.stereotype.Service;

/**
 * Rutina actual (R2) y el ciclo de dias de cada rutina.
 *
 * <p>La actual es la que el usuario eligio ("Usar como rutina actual"). Si no eligio ninguna, o la
 * borro, se deduce como antes: la mas reciente entre la ultima entrenada y la ultima creada o editada.
 * Hoy, la lista de rutinas y el detalle usan la misma regla, asi que siempre coinciden.
 */
@Service
public class CurrentRoutineService {
    private final TrainingStatsRepository statsRepository;
    private final RoutineReadService routineReadService;
    private final RoutineWriteRepository routineWriteRepository;

    public CurrentRoutineService(
            TrainingStatsRepository statsRepository,
            RoutineReadService routineReadService,
            RoutineWriteRepository routineWriteRepository
    ) {
        this.statsRepository = statsRepository;
        this.routineReadService = routineReadService;
        this.routineWriteRepository = routineWriteRepository;
    }

    public Optional<UUID> resolve(UUID userId) {
        Optional<UUID> chosen = statsRepository.findChosenCurrentRoutine(userId);
        if (chosen.isPresent()) {
            return chosen;
        }
        return Stream.of(
                        statsRepository.findLastTrainedActiveRoutine(userId),
                        statsRepository.findLatestUpdatedActiveRoutine(userId))
                .flatMap(Optional::stream)
                .max(Comparator.comparing(RoutineCandidate::at))
                .map(RoutineCandidate::routineId);
    }

    public List<RoutineResponse> routines(UUID categoryId) {
        UUID userId = CurrentUser.id();
        Optional<UUID> current = resolve(userId);
        return routineReadService.routines(categoryId).stream()
                .map(routine -> decorate(routine, userId, current))
                .toList();
    }

    /** Rutina sin el ciclo (lo agrega {@link #decorate}). */
    RoutineResponse readRoutine(UUID routineId, UUID userId) {
        return routineReadService.getRoutine(routineId, userId);
    }

    /**
     * La rutina actual de un usuario con su ciclo y su plan de hoy, sin depender del pedido (D5: recordatorios).
     * Vacio si no tiene rutina.
     */
    public Optional<RoutineResponse> currentFor(UUID userId, ZoneId zone, Instant now) {
        Optional<UUID> currentId = resolve(userId);
        return currentId.map(id -> decorate(readRoutine(id, userId), userId, currentId, zone, now));
    }

    public RoutineResponse getRoutine(UUID routineId) {
        return decorate(routineReadService.getRoutine(routineId));
    }

    /** La rutina con su ciclo para el usuario actual (respuesta de crear, editar o duplicar). */
    public RoutineResponse decorate(RoutineResponse routine) {
        UUID userId = CurrentUser.id();
        return decorate(routine, userId, resolve(userId));
    }

    /** Elige la rutina actual. 404 si no es una rutina activa del usuario. */
    public RoutineResponse setCurrent(UUID routineId) {
        UUID userId = CurrentUser.id();
        RoutineResponse routine = routineReadService.getRoutine(routineId);
        routineWriteRepository.setCurrentRoutine(userId, routineId);
        return decorate(routine, userId, Optional.of(routineId));
    }

    /**
     * Agrega a la rutina cuando se entreno cada dia, la vuelta actual (hechos, pendiente y el que toca: R5)
     * y si es la actual. Las plantillas se devuelven tal cual.
     */
    public RoutineResponse decorate(RoutineResponse routine, UUID userId, Optional<UUID> currentId) {
        return decorate(routine, userId, currentId, TimeZones.ofCurrentRequest(), Instant.now());
    }

    /**
     * Igual, con la zona del telefono: con dias de la semana (D4) el dia que toca sale del calendario de esta
     * semana (lo pendiente primero), igual que en Hoy.
     */
    public RoutineResponse decorate(RoutineResponse routine, UUID userId, Optional<UUID> currentId, ZoneId zone, Instant now) {
        if (routine.isTemplate()) {
            return routine;
        }
        UUID routineId = UUID.fromString(routine.id());
        List<DaySession> sessions = statsRepository.findDaySessions(userId, routineId);
        Map<UUID, Instant> lastByDay = new HashMap<>();
        sessions.forEach(session -> lastByDay.merge(session.dayId(), session.completedAt(),
                (a, b) -> a.isAfter(b) ? a : b));
        List<UUID> orderedDayIds = routine.days().stream()
                .sorted(Comparator.comparingInt(RoutineDayResponse::dayIndex))
                .map(day -> UUID.fromString(day.id()))
                .toList();
        TrainingCalendar.Cycle cycle = TrainingCalendar.cycle(orderedDayIds, sessions);
        List<RoutineDayResponse> days = routine.days().stream()
                .map(day -> {
                    UUID dayId = UUID.fromString(day.id());
                    return day.withTraining(
                            iso(lastByDay.get(dayId)),
                            cycle.doneInRound().containsKey(dayId),
                            iso(cycle.pendingSince().get(dayId)));
                })
                .toList();
        String nextDayId = cycle.nextDayId().map(UUID::toString).orElse(null);
        String lastTrainedAt = sessions.isEmpty() ? null : iso(sessions.get(sessions.size() - 1).completedAt());
        boolean isCurrent = currentId.map(routineId::equals).orElse(false);
        TodayResponse.Plan plan = plan(userId, routine, zone, now.atZone(zone).toLocalDate());
        if (plan != null) {
            nextDayId = plan.suggestedDayId() != null
                    ? plan.suggestedDayId()
                    : plan.next() == null ? nextDayId : plan.next().dayId();
        }
        return routine.withTraining(isCurrent, lastTrainedAt, nextDayId, iso(cycle.roundStartedAt()), days, plan);
    }

    /** Plan de hoy de una rutina por dias de la semana; null si no tiene dias fijos (sigue con las vueltas). */
    TodayResponse.Plan plan(UUID userId, RoutineResponse routine, ZoneId zone, LocalDate today) {
        List<TrainingCalendar.ScheduledDay> days = routine.days().stream()
                .map(day -> new TrainingCalendar.ScheduledDay(UUID.fromString(day.id()),
                        day.weekdays() == null ? List.of() : day.weekdays()))
                .toList();
        if (!TrainingCalendar.isScheduled(days)) {
            return null;
        }
        LocalDate monday = TrainingCalendar.weekStart(today);
        List<TodayResponse.WeekSession> weekSessions = statsRepository.findWeekSessions(
                userId, zone.getId(), monday.atStartOfDay(zone).toInstant(), monday.plusWeeks(1).atStartOfDay(zone).toInstant());
        List<TrainingCalendar.DoneSession> sessions = weekSessions.stream()
                .map(session -> new TrainingCalendar.DoneSession(
                        LocalDate.parse(session.date()),
                        session.routineDayId() == null ? null : UUID.fromString(session.routineDayId())))
                .toList();
        TrainingCalendar.DayPlan plan = TrainingCalendar.plan(days, sessions, statsRepository.findSkips(userId, monday, today), today);
        java.util.Set<String> ownDays = routine.days().stream().map(RoutineDayResponse::id).collect(java.util.stream.Collectors.toSet());
        List<String> doneDayIds = weekSessions.stream()
                .map(TodayResponse.WeekSession::routineDayId)
                .filter(id -> id != null && ownDays.contains(id))
                .distinct()
                .toList();
        return new TodayResponse.Plan(
                plan.status().name(),
                plan.suggested() == null ? null : plan.suggested().dayId().toString(),
                plan.suggested() == null ? null : plan.suggested().date().toString(),
                plan.todayDayId() == null ? null : plan.todayDayId().toString(),
                plan.todaySkipped(),
                plan.trainedToday(),
                plan.pending().stream().map(CurrentRoutineService::planDay).toList(),
                plan.next() == null ? null : planDay(plan.next()),
                doneDayIds);
    }

    private static TodayResponse.PlanDay planDay(TrainingCalendar.Occurrence occurrence) {
        return new TodayResponse.PlanDay(occurrence.dayId().toString(), occurrence.date().toString());
    }

    private static String iso(Instant value) {
        return value == null ? null : value.toString();
    }
}

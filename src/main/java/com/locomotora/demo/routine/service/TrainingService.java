package com.locomotora.demo.routine.service;

import com.locomotora.demo.common.ApiException;
import com.locomotora.demo.common.CurrentUser;
import com.locomotora.demo.progress.energy.WorkoutEnergyService;
import com.locomotora.demo.routine.dto.LastPerformanceResponse;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.dto.TodayResponse;
import com.locomotora.demo.routine.dto.WorkoutSessionResponse;
import com.locomotora.demo.routine.repository.TrainingStatsRepository;
import com.locomotora.demo.routine.repository.WorkoutHistoryRepository;
import com.locomotora.demo.routine.repository.WorkoutSessionWriteRepository;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

@Service
public class TrainingService {
    static final int MAX_EXERCISE_IDS = 100;
    /** Cuanto historial se mira para la racha. */
    static final int STREAK_LOOKBACK_WEEKS = 104;
    /** Semanas que muestran las tarjetas de progreso de Hoy (racha y volumen). */
    static final int PROGRESS_WEEKS = 8;

    private final TrainingStatsRepository statsRepository;
    private final WorkoutSessionWriteRepository sessionRepository;
    private final CurrentRoutineService currentRoutineService;
    private final WorkoutHistoryRepository historyRepository;

    public TrainingService(
            TrainingStatsRepository statsRepository,
            WorkoutSessionWriteRepository sessionRepository,
            CurrentRoutineService currentRoutineService,
            WorkoutHistoryRepository historyRepository
    ) {
        this.statsRepository = statsRepository;
        this.sessionRepository = sessionRepository;
        this.currentRoutineService = currentRoutineService;
        this.historyRepository = historyRepository;
    }

    public List<LastPerformanceResponse> lastPerformance(List<UUID> exerciseIds) {
        UUID userId = CurrentUser.id();
        Set<UUID> ids = new LinkedHashSet<>(exerciseIds);
        if (ids.isEmpty()) {
            return List.of();
        }
        if (ids.size() > MAX_EXERCISE_IDS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "At most " + MAX_EXERCISE_IDS + " exercise ids");
        }
        var last = statsRepository.findLastSessions(userId, ids);
        var best = statsRepository.findBestSets(userId, ids);
        var energy = statsRepository.findEnergyInfo(userId, ids, Instant.now().minus(WorkoutEnergyService.BEST_WINDOW));
        var muscles = historyRepository.findMuscleShares(ids);
        return ids.stream()
                .map(id -> new LastPerformanceResponse(
                        id.toString(), last.get(id), best.get(id), energy.get(id), muscles.getOrDefault(id, List.of())))
                .toList();
    }

    public TodayResponse today(String timeZone, Instant now) {
        UUID userId = CurrentUser.id();
        ZoneId zone = parseZone(timeZone);
        LocalDate today = now.atZone(zone).toLocalDate();

        // La rutina actual (elegida o deducida) con su ciclo: el dia que toca viene calculado.
        Optional<RoutineResponse> routine = currentRoutineService.currentFor(userId, zone, now);
        String nextDayId = routine.map(RoutineResponse::nextDayId).orElse(null);
        int target = targetDays(userId, routine);

        LocalDate weekStart = TrainingCalendar.weekStart(today);
        Instant since = weekStart.minusWeeks(STREAK_LOOKBACK_WEEKS).atStartOfDay(zone).toInstant();
        List<LocalDate> trainedDates = statsRepository.findTrainedDates(userId, zone.getId(), since);
        List<String> thisWeek = trainedDates.stream()
                .filter(date -> !date.isBefore(weekStart) && date.isBefore(weekStart.plusWeeks(1)))
                .map(LocalDate::toString)
                .toList();

        WorkoutSessionResponse lastSession = statsRepository.findLastSessionId(userId)
                .flatMap(id -> sessionRepository.findSessionSummary(id, userId))
                .orElse(null);

        List<TodayResponse.WeekSession> weekSessions = statsRepository.findWeekSessions(
                userId, zone.getId(), weekStart.atStartOfDay(zone).toInstant(),
                weekStart.plusWeeks(1).atStartOfDay(zone).toInstant());

        // D2: con dias de la semana, lo que toca sale del calendario (lo calcula decorate, igual que en Rutinas).
        TodayResponse.Plan plan = routine.map(RoutineResponse::plan).orElse(null);

        return new TodayResponse(
                routine.orElse(null),
                nextDayId,
                new TodayResponse.Week(weekStart.toString(), thisWeek, target, weekSessions),
                TrainingCalendar.weekStreak(trainedDates, today, target),
                lastSession,
                progress(userId, zone, today, trainedDates, target),
                plan
        );
    }

    /**
     * D2: saltar el dia de rutina que tocaba en {@code date} (hoy o pendiente de esta semana). Con {@code skip}
     * false se deshace. Devuelve Hoy actualizado.
     */
    public TodayResponse skipDay(UUID routineDayId, String date, boolean skip, String timeZone, Instant now) {
        UUID userId = CurrentUser.id();
        ZoneId zone = parseZone(timeZone);
        LocalDate today = now.atZone(zone).toLocalDate();
        LocalDate occurrence;
        try {
            occurrence = date == null || date.isBlank() ? today : LocalDate.parse(date.trim());
        } catch (java.time.format.DateTimeParseException invalid) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "date must be yyyy-MM-dd");
        }
        if (occurrence.isAfter(today) || occurrence.isBefore(TrainingCalendar.weekStart(today))) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Only days of this week up to today can be skipped");
        }
        if (!statsRepository.isOwnedRoutineDay(userId, routineDayId)) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Routine day not found");
        }
        if (skip) {
            statsRepository.insertSkip(userId, routineDayId, occurrence);
        } else {
            statsRepository.deleteSkip(userId, routineDayId, occurrence);
        }
        return today(timeZone, now);
    }

    /** Tarjetas de progreso de Hoy: semanas cumplidas, entrenos del mes, volumen semanal y ultimo record. */
    private TodayResponse.Progress progress(UUID userId, ZoneId zone, LocalDate today, List<LocalDate> trainedDates, int target) {
        LocalDate monthStart = today.withDayOfMonth(1);
        TrainingStatsRepository.MonthCounts months = statsRepository.countMonthWorkouts(
                userId,
                monthStart.minusMonths(1).atStartOfDay(zone).toInstant(),
                monthStart.atStartOfDay(zone).toInstant());

        LocalDate firstWeek = TrainingCalendar.weekStart(today).minusWeeks(PROGRESS_WEEKS - 1L);
        Map<LocalDate, BigDecimal> volumeByWeek = new HashMap<>();
        Map<LocalDate, BigDecimal> energyByWeek = new HashMap<>();
        historyRepository.findWeeklyTotals(userId, zone.getId(), firstWeek.atStartOfDay(zone).toInstant())
                .forEach(row -> {
                    volumeByWeek.put(row.weekStart(), row.volume());
                    energyByWeek.put(row.weekStart(), row.energy());
                });
        List<BigDecimal> volume = new ArrayList<>(PROGRESS_WEEKS);
        List<BigDecimal> energy = new ArrayList<>(PROGRESS_WEEKS);
        for (int i = 0; i < PROGRESS_WEEKS; i++) {
            volume.add(volumeByWeek.getOrDefault(firstWeek.plusWeeks(i), BigDecimal.ZERO));
            energy.add(energyByWeek.getOrDefault(firstWeek.plusWeeks(i), BigDecimal.ZERO));
        }

        return new TodayResponse.Progress(
                TrainingCalendar.weeksMet(trainedDates, today, target, PROGRESS_WEEKS),
                months == null ? 0 : months.current(),
                months == null ? 0 : months.previous(),
                volume,
                statsRepository.findLastRecord(userId).orElse(null),
                energy
        );
    }

    private int targetDays(UUID userId, Optional<RoutineResponse> routine) {
        Integer fromRoutine = routine.map(RoutineResponse::daysPerWeek).orElse(null);
        if (fromRoutine == null || fromRoutine < 1) {
            fromRoutine = routine.map(r -> r.days().size()).filter(size -> size > 0).orElse(null);
        }
        int value = fromRoutine != null ? fromRoutine : statsRepository.findProfileTrainingDays(userId).orElse(3);
        return Math.min(7, Math.max(1, value));
    }

    public static ZoneId parseZone(String timeZone) {
        if (timeZone == null || timeZone.isBlank()) {
            return ZoneOffset.UTC;
        }
        try {
            return ZoneId.of(timeZone.trim());
        } catch (DateTimeException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown time zone");
        }
    }
}

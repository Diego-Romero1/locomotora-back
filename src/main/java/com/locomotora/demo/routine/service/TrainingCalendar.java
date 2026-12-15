package com.locomotora.demo.routine.service;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/** Reglas puras de calendario: que dia toca (vueltas), la semana y la racha. */
public final class TrainingCalendar {
    private TrainingCalendar() {
    }

    /** Un entrenamiento de un dia de la rutina. */
    public record DaySession(UUID dayId, Instant completedAt) {
    }

    /**
     * Estado de la vuelta actual. {@code doneInRound}: dias hechos en esta vuelta y cuando.
     * {@code pendingSince}: el dia que tocaba cuando se hizo otro en su lugar, y desde cuando quedo pendiente.
     * {@code roundStartedAt}: primer entrenamiento de la vuelta (null si todavia no empezo).
     */
    public record Cycle(
            Optional<UUID> nextDayId,
            Map<UUID, Instant> doneInRound,
            Map<UUID, Instant> pendingSince,
            Instant roundStartedAt
    ) {
    }

    /**
     * Vueltas (R5): cada dia de la rutina se hace una vez por vuelta y toca el primero que falta, en orden.
     * Si se hace otro, el que tocaba queda pendiente y sigue primero. Al completar todos empieza otra vuelta.
     * Los entrenamientos de dias que ya no existen se ignoran; un dia nuevo entra como faltante.
     *
     * @param orderedDayIds dias en el orden de la rutina
     * @param sessions      entrenamientos de la rutina, del mas viejo al mas nuevo
     */
    public static Cycle cycle(List<UUID> orderedDayIds, List<DaySession> sessions) {
        if (orderedDayIds.isEmpty()) {
            return new Cycle(Optional.empty(), Map.of(), Map.of(), null);
        }
        Set<UUID> known = Set.copyOf(orderedDayIds);
        Map<UUID, Instant> done = new LinkedHashMap<>();
        Map<UUID, Instant> skipped = new LinkedHashMap<>();
        Instant start = null;
        for (DaySession session : sessions) {
            if (session.dayId() == null || !known.contains(session.dayId())) {
                continue;
            }
            UUID due = firstMissing(orderedDayIds, done);
            if (!session.dayId().equals(due) && !done.containsKey(session.dayId())) {
                skipped.putIfAbsent(due, session.completedAt());
            }
            if (!done.containsKey(session.dayId())) {
                done.put(session.dayId(), session.completedAt());
                if (start == null) {
                    start = session.completedAt();
                }
            }
            if (done.size() == orderedDayIds.size()) {
                done.clear();
                skipped.clear();
                start = null;
            }
        }
        Map<UUID, Instant> pending = new LinkedHashMap<>(skipped);
        pending.keySet().removeIf(done::containsKey);
        return new Cycle(Optional.of(firstMissing(orderedDayIds, done)), Map.copyOf(done), Map.copyOf(pending), start);
    }

    private static UUID firstMissing(List<UUID> orderedDayIds, Map<UUID, Instant> done) {
        return orderedDayIds.stream().filter(id -> !done.containsKey(id)).findFirst().orElse(orderedDayIds.get(0));
    }

    /** Dia de rutina con sus dias de la semana (1 = lunes ... 7 = domingo). */
    public record ScheduledDay(UUID dayId, List<Integer> weekdays) {
    }

    /** Un entrenamiento hecho: fecha local y dia de rutina. */
    public record DoneSession(LocalDate date, UUID dayId) {
    }

    /** Un dia de rutina que tocaba (o toca) en una fecha. */
    public record Occurrence(UUID dayId, LocalDate date) {
    }

    /** Que mostrar hoy con una rutina por dias de la semana. */
    public enum PlanStatus {
        /** Hoy toca su dia y todavia no se hizo. */
        TRAIN,
        /** Quedo pendiente un dia de antes en la semana: se sugiere primero. */
        PENDING,
        /** Lo de hoy ya esta hecho (o se entreno en un dia libre) y no queda nada pendiente. */
        DONE,
        /** Hoy no toca nada (o se salto) y no queda nada pendiente. */
        REST
    }

    /**
     * @param suggested   dia que se sugiere hoy: el pendiente mas viejo, si no el de hoy (null en DONE y REST)
     * @param todayDayId  dia que toca hoy por dia de la semana (null si hoy es libre)
     * @param pending     dias que tocaban antes en la semana y no se hicieron ni saltaron, del mas viejo al mas nuevo
     * @param next        proximo dia que toca despues de hoy (para "manana toca")
     */
    public record DayPlan(
            PlanStatus status,
            Occurrence suggested,
            UUID todayDayId,
            boolean todaySkipped,
            boolean trainedToday,
            List<Occurrence> pending,
            Occurrence next
    ) {
    }

    /** Tiene dias fijos: al menos un dia de rutina con dia de la semana. */
    public static boolean isScheduled(List<ScheduledDay> days) {
        return days.stream().anyMatch(day -> day.weekdays() != null && !day.weekdays().isEmpty());
    }

    /**
     * D2: que toca hoy con dias de la semana. Cada fecha de la semana (lunes a hoy) con un dia asignado es una
     * ocurrencia; los entrenamientos de la semana las cubren en orden (un entrenamiento cubre una sola, aunque se
     * haya hecho otro dia). Lo que no se cubrio ni se salto antes de hoy queda pendiente hasta el domingo, y se
     * sugiere antes que lo de hoy. Si el mismo dia de rutina vuelve a tocar despues, la vez vieja se descarta:
     * no se hace dos veces lo mismo por atrasarse.
     */
    public static DayPlan plan(List<ScheduledDay> days, List<DoneSession> sessions, Set<Occurrence> skipped, LocalDate today) {
        Map<Integer, UUID> byWeekday = new LinkedHashMap<>();
        Set<UUID> known = new java.util.HashSet<>();
        for (ScheduledDay day : days) {
            known.add(day.dayId());
            for (Integer weekday : day.weekdays() == null ? List.<Integer>of() : day.weekdays()) {
                byWeekday.putIfAbsent(weekday, day.dayId());
            }
        }
        LocalDate monday = weekStart(today);

        List<Occurrence> occurrences = new java.util.ArrayList<>();
        for (LocalDate date = monday; !date.isAfter(today); date = date.plusDays(1)) {
            UUID dayId = byWeekday.get(date.getDayOfWeek().getValue());
            if (dayId != null) {
                occurrences.add(new Occurrence(dayId, date));
            }
        }

        List<DoneSession> week = sessions.stream()
                .filter(session -> session.dayId() != null && known.contains(session.dayId()))
                .filter(session -> !session.date().isBefore(monday) && !session.date().isAfter(today))
                .sorted(java.util.Comparator.comparing(DoneSession::date))
                .collect(Collectors.toCollection(java.util.ArrayList::new));
        boolean trainedToday = sessions.stream().anyMatch(session -> session.date().equals(today));

        Set<Occurrence> covered = new java.util.HashSet<>();
        for (Occurrence occurrence : occurrences) {
            if (skipped.contains(occurrence)) {
                continue;
            }
            for (int i = 0; i < week.size(); i++) {
                if (week.get(i).dayId().equals(occurrence.dayId())) {
                    covered.add(occurrence);
                    week.remove(i);
                    break;
                }
            }
        }

        UUID todayDayId = byWeekday.get(today.getDayOfWeek().getValue());
        Occurrence todayOccurrence = todayDayId == null ? null : new Occurrence(todayDayId, today);
        boolean todaySkipped = todayOccurrence != null && skipped.contains(todayOccurrence);
        boolean todayDone = todayOccurrence != null && covered.contains(todayOccurrence);

        List<Occurrence> pending = new java.util.ArrayList<>();
        for (int i = 0; i < occurrences.size(); i++) {
            Occurrence occurrence = occurrences.get(i);
            if (!occurrence.date().isBefore(today) || covered.contains(occurrence) || skipped.contains(occurrence)) {
                continue;
            }
            boolean repeatsLater = occurrences.subList(i + 1, occurrences.size()).stream()
                    .anyMatch(later -> later.dayId().equals(occurrence.dayId()));
            if (!repeatsLater) {
                pending.add(occurrence);
            }
        }

        Occurrence next = null;
        for (int offset = 1; offset <= 7 && next == null; offset++) {
            LocalDate date = today.plusDays(offset);
            UUID dayId = byWeekday.get(date.getDayOfWeek().getValue());
            if (dayId != null) {
                next = new Occurrence(dayId, date);
            }
        }

        PlanStatus status;
        Occurrence suggested = null;
        if (!pending.isEmpty()) {
            status = PlanStatus.PENDING;
            suggested = pending.get(0);
        } else if (todayOccurrence != null && !todayDone && !todaySkipped) {
            status = PlanStatus.TRAIN;
            suggested = todayOccurrence;
        } else if (todayDone || trainedToday) {
            status = PlanStatus.DONE;
        } else {
            status = PlanStatus.REST;
        }
        return new DayPlan(status, suggested, todayDayId, todaySkipped, trainedToday, List.copyOf(pending), next);
    }

    public static LocalDate weekStart(LocalDate date) {
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /**
     * Semanas seguidas (lunes a domingo) con al menos {@code targetDays} dias entrenados.
     * La semana actual suma si ya se cumplio; si todavia no, no corta la racha.
     */
    public static int weekStreak(Collection<LocalDate> trainedDates, LocalDate today, int targetDays) {
        int target = Math.max(1, targetDays);
        Set<LocalDate> weeks = trainedDates.stream().map(TrainingCalendar::weekStart).collect(Collectors.toSet());
        if (weeks.isEmpty()) {
            return 0;
        }
        Set<LocalDate> days = Set.copyOf(trainedDates);

        LocalDate week = weekStart(today);
        int streak = 0;
        if (daysInWeek(days, week) >= target) {
            streak = 1;
        }
        week = week.minusWeeks(1);
        while (daysInWeek(days, week) >= target) {
            streak += 1;
            week = week.minusWeeks(1);
        }
        return streak;
    }

    /** Si se cumplio el objetivo en cada una de las ultimas {@code count} semanas, de la mas vieja a la actual. */
    public static List<Boolean> weeksMet(Collection<LocalDate> trainedDates, LocalDate today, int targetDays, int count) {
        int target = Math.max(1, targetDays);
        Set<LocalDate> days = Set.copyOf(trainedDates);
        LocalDate current = weekStart(today);
        List<Boolean> result = new java.util.ArrayList<>(count);
        for (int i = count - 1; i >= 0; i--) {
            result.add(daysInWeek(days, current.minusWeeks(i)) >= target);
        }
        return result;
    }

    static int daysInWeek(Set<LocalDate> days, LocalDate weekStart) {
        int count = 0;
        for (int i = 0; i < 7; i++) {
            if (days.contains(weekStart.plusDays(i))) {
                count += 1;
            }
        }
        return count;
    }
}

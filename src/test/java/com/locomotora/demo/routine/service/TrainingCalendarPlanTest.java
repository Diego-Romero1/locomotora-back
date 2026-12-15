package com.locomotora.demo.routine.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.locomotora.demo.routine.service.TrainingCalendar.DayPlan;
import com.locomotora.demo.routine.service.TrainingCalendar.DoneSession;
import com.locomotora.demo.routine.service.TrainingCalendar.Occurrence;
import com.locomotora.demo.routine.service.TrainingCalendar.PlanStatus;
import com.locomotora.demo.routine.service.TrainingCalendar.ScheduledDay;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** D2: que toca hoy con dias de la semana (pecho lunes, espalda miercoles, piernas viernes). */
class TrainingCalendarPlanTest {
    private final UUID chest = UUID.randomUUID();
    private final UUID back = UUID.randomUUID();
    private final UUID legs = UUID.randomUUID();
    private final List<ScheduledDay> days = List.of(
            new ScheduledDay(chest, List.of(1)),
            new ScheduledDay(back, List.of(3)),
            new ScheduledDay(legs, List.of(5)));

    // Semana del lunes 14 al domingo 20 de diciembre de 2026.
    private final LocalDate monday = LocalDate.of(2026, 12, 14);
    private final LocalDate tuesday = monday.plusDays(1);
    private final LocalDate wednesday = monday.plusDays(2);
    private final LocalDate saturday = monday.plusDays(5);

    private DayPlan plan(List<DoneSession> sessions, Set<Occurrence> skipped, LocalDate today) {
        return TrainingCalendar.plan(days, sessions, skipped, today);
    }

    @Test
    void scheduledDayIsDueToday() {
        DayPlan plan = plan(List.of(), Set.of(), monday);
        assertEquals(PlanStatus.TRAIN, plan.status());
        assertEquals(new Occurrence(chest, monday), plan.suggested());
        assertEquals(new Occurrence(back, wednesday), plan.next());
    }

    @Test
    void missedDayCarriesOverToTheNextFreeDay() {
        DayPlan plan = plan(List.of(), Set.of(), tuesday);
        assertEquals(PlanStatus.PENDING, plan.status());
        assertEquals(new Occurrence(chest, monday), plan.suggested());
        assertNull(plan.todayDayId());
    }

    @Test
    void pendingGoesBeforeTodaysOwnDay() {
        DayPlan plan = plan(List.of(), Set.of(), wednesday);
        assertEquals(PlanStatus.PENDING, plan.status());
        assertEquals(chest, plan.suggested().dayId());
        assertEquals(back, plan.todayDayId());
    }

    @Test
    void doingThePendingDayClearsItAndTodaysDayIsNext() {
        DayPlan plan = plan(List.of(new DoneSession(wednesday, chest)), Set.of(), wednesday);
        assertEquals(PlanStatus.TRAIN, plan.status());
        assertEquals(new Occurrence(back, wednesday), plan.suggested());
        assertTrue(plan.trainedToday());
    }

    @Test
    void skippingThePendingDayRemovesIt() {
        DayPlan plan = plan(List.of(), Set.of(new Occurrence(chest, monday)), tuesday);
        assertEquals(PlanStatus.REST, plan.status());
        assertTrue(plan.pending().isEmpty());
    }

    @Test
    void skippingTodayLeavesARestDay() {
        DayPlan plan = plan(List.of(), Set.of(new Occurrence(chest, monday)), monday);
        assertEquals(PlanStatus.REST, plan.status());
        assertTrue(plan.todaySkipped());
    }

    @Test
    void doneTodayAndNothingPending() {
        DayPlan plan = plan(List.of(new DoneSession(monday, chest)), Set.of(), monday);
        assertEquals(PlanStatus.DONE, plan.status());
        assertNull(plan.suggested());
    }

    @Test
    void trainingOnAFreeDayStillCountsForTheDayItCovers() {
        // Espalda hecha el martes (antes de su miercoles): el miercoles ya no la pide.
        DayPlan plan = plan(List.of(new DoneSession(monday, chest), new DoneSession(tuesday, back)), Set.of(), wednesday);
        assertEquals(PlanStatus.DONE, plan.status());
    }

    @Test
    void pendingDoesNotCrossTheWeek() {
        // Lunes de la semana siguiente: lo que falto la semana anterior ya no se arrastra.
        DayPlan plan = plan(List.of(), Set.of(), monday.plusWeeks(1));
        assertEquals(PlanStatus.TRAIN, plan.status());
        assertTrue(plan.pending().isEmpty());
    }

    @Test
    void restDayWithNothingPending() {
        DayPlan plan = plan(List.of(
                new DoneSession(monday, chest), new DoneSession(wednesday, back), new DoneSession(monday.plusDays(4), legs)),
                Set.of(), saturday);
        assertEquals(PlanStatus.REST, plan.status());
        assertFalse(plan.trainedToday());
        assertEquals(new Occurrence(chest, monday.plusWeeks(1)), plan.next());
    }

    @Test
    void theSameDayDueAgainReplacesTheOldMissedOne() {
        // A lunes y jueves: si falto el lunes, el jueves pide A una sola vez.
        UUID a = UUID.randomUUID();
        List<ScheduledDay> twice = List.of(new ScheduledDay(a, List.of(1, 4)));
        DayPlan plan = TrainingCalendar.plan(twice, List.of(), Set.of(), monday.plusDays(3));
        assertEquals(PlanStatus.TRAIN, plan.status());
        assertTrue(plan.pending().isEmpty());
    }

    @Test
    void sessionsOfOtherRoutinesDoNotCount() {
        DayPlan plan = plan(List.of(new DoneSession(monday, UUID.randomUUID())), Set.of(), monday);
        assertEquals(PlanStatus.TRAIN, plan.status());
        assertTrue(plan.trainedToday());
    }

    @Test
    void unscheduledRoutineIsNotScheduled() {
        assertFalse(TrainingCalendar.isScheduled(List.of(new ScheduledDay(chest, List.of()))));
        assertTrue(TrainingCalendar.isScheduled(days));
    }
}

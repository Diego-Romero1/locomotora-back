package com.locomotora.demo.reminder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.locomotora.demo.ai.service.CoachTipService;
import com.locomotora.demo.common.ApiException;
import com.locomotora.demo.reminder.ReminderRepository.Candidate;
import com.locomotora.demo.routine.dto.ExerciseResponse;
import com.locomotora.demo.routine.dto.RoutineDayResponse;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.dto.TodayResponse;
import com.locomotora.demo.routine.service.CurrentRoutineService;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** D5: recordatorio "Hoy toca X" desde el servidor. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class ReminderServiceTest {
    private static final String ZONE = "America/Argentina/Buenos_Aires";
    private final UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final String legs = "00000000-0000-0000-0000-000000000103";
    private final LocalDate date = LocalDate.of(2026, 12, 16);
    private final Candidate candidate = new Candidate(userId, LocalTime.of(19, 0), ZONE);

    @Mock
    private ReminderRepository repository;
    @Mock
    private ExpoPushClient push;
    @Mock
    private CurrentRoutineService currentRoutineService;
    @Mock
    private CoachTipService coachTipService;

    private ReminderService service;

    @BeforeEach
    void setUp() {
        service = new ReminderService(repository, push, currentRoutineService, coachTipService);
        when(repository.findCandidates()).thenReturn(List.of(candidate));
        when(repository.alreadyHandled(userId, date)).thenReturn(false);
        when(repository.claim(eq(userId), eq(date), any())).thenReturn(true);
        when(repository.findTokens(userId)).thenReturn(List.of("ExponentPushToken[abcdefghijkl]"));
        when(push.send(any(), any())).thenReturn(new ExpoPushClient.Result(List.of("ExponentPushToken[abcdefghijkl]"), List.of()));
        TestingAuthenticationToken authentication = new TestingAuthenticationToken(userId.toString(), null);
        authentication.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    /** Hora local de Buenos Aires (UTC-3) el miercoles 16. */
    private static Instant at(int hour, int minute) {
        return LocalDate.of(2026, 12, 16).atTime(hour, minute).atZone(ZoneId.of(ZONE)).toInstant();
    }

    private void routineWith(String status, String suggestedDayId) {
        RoutineDayResponse day = new RoutineDayResponse(legs, 1, "Piernas", null,
                List.of(new ExerciseResponse("e1", "x1", "Sentadilla", 4, 8, null, null, 120, null, null, null)), List.of(3));
        TodayResponse.Plan plan = new TodayResponse.Plan(status, suggestedDayId, suggestedDayId == null ? null : "2026-12-16",
                legs, false, false, List.of(), null, List.of());
        RoutineResponse routine = new RoutineResponse("r1", "Fuerza 3 días", null, null, null, 60, 3, null, null, null,
                "MANUAL", false, null, List.of(day), List.of()).withTraining(true, null, suggestedDayId, null, List.of(day), plan);
        when(currentRoutineService.currentFor(eq(userId), any(), any())).thenReturn(Optional.of(routine));
    }

    @Test
    void sendAtIsThreeHoursBeforeButNotBeforeSevenAndAtLeastOneHourBefore() {
        assertEquals(LocalTime.of(16, 0), ReminderService.sendAt(LocalTime.of(19, 0)));
        assertEquals(LocalTime.of(7, 0), ReminderService.sendAt(LocalTime.of(9, 0)));
        assertEquals(LocalTime.of(6, 30), ReminderService.sendAt(LocalTime.of(7, 30)));
        assertEquals(LocalTime.of(4, 0), ReminderService.sendAt(LocalTime.of(5, 0)));
        assertEquals(LocalTime.MIDNIGHT, ReminderService.sendAt(LocalTime.of(0, 30)));
        assertEquals(LocalTime.of(14, 0), ReminderService.tipFrom(LocalTime.of(16, 0)));
        assertEquals(LocalTime.MIDNIGHT, ReminderService.tipFrom(LocalTime.of(1, 0)));
    }

    @Test
    void atReminderTimeTheCoachTipGoesInTheNotification() {
        routineWith("TRAIN", legs);
        when(coachTipService.preWorkoutTip(eq(userId), eq(date), any(), any(), eq(LocalTime.of(19, 0)), eq(true)))
                .thenReturn(Optional.of("Come arroz con pollo 2 h antes y lleva agua."));

        assertEquals(1, service.tick(at(16, 5)));

        ArgumentCaptor<ExpoPushClient.Message> message = ArgumentCaptor.forClass(ExpoPushClient.Message.class);
        verify(push).send(eq(List.of("ExponentPushToken[abcdefghijkl]")), message.capture());
        assertEquals("Hoy toca Piernas · 19:00", message.getValue().title());
        assertEquals("Come arroz con pollo 2 h antes y lleva agua.", message.getValue().body());
        verify(repository).finish(userId, date, true, true);
    }

    @Test
    void withoutAiTheNoticeGoesWithoutATip() {
        routineWith("PENDING", legs);
        when(coachTipService.preWorkoutTip(any(), any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.empty());

        service.tick(at(16, 5));

        ArgumentCaptor<ExpoPushClient.Message> message = ArgumentCaptor.forClass(ExpoPushClient.Message.class);
        verify(push).send(any(), message.capture());
        assertEquals("Quedó pendiente Piernas · 19:00", message.getValue().title());
        assertEquals("Fuerza 3 días · 1 ejercicios", message.getValue().body());
        verify(repository).finish(userId, date, true, false);
    }

    @Test
    void beforeTheReminderOnlyTheTipIsPrepared() {
        routineWith("TRAIN", legs);
        when(coachTipService.preWorkoutTip(any(), any(), any(), any(), any(), anyBoolean())).thenReturn(Optional.of("Consejo listo para luego."));

        assertEquals(0, service.tick(at(14, 30)));

        verify(coachTipService).preWorkoutTip(eq(userId), eq(date), any(), any(), any(), eq(true));
        verify(push, never()).send(any(), any());
        verify(repository, never()).claim(any(), any(), any());
    }

    @Test
    void tooEarlyOrAfterTrainingNothingHappens() {
        routineWith("TRAIN", legs);

        service.tick(at(11, 0));
        service.tick(at(19, 10));

        verify(currentRoutineService, never()).currentFor(any(), any(), any());
        verify(push, never()).send(any(), any());
    }

    @Test
    void restDoneOrSkippedDaysGetNoNotice() {
        routineWith("REST", null);

        assertEquals(0, service.tick(at(16, 5)));
        verify(push, never()).send(any(), any());
        verify(coachTipService, never()).preWorkoutTip(any(), any(), any(), any(), any(), anyBoolean());
    }

    @Test
    void onlyOneNoticePerDay() {
        routineWith("TRAIN", legs);
        when(repository.alreadyHandled(userId, date)).thenReturn(true);

        assertEquals(0, service.tick(at(17, 0)));
        verify(push, never()).send(any(), any());
    }

    @Test
    void tokensThatNoLongerExistAreRemoved() {
        routineWith("TRAIN", legs);
        when(push.send(any(), any())).thenReturn(new ExpoPushClient.Result(List.of(), List.of("ExponentPushToken[abcdefghijkl]")));

        service.tick(at(16, 5));

        verify(repository).deleteToken("ExponentPushToken[abcdefghijkl]");
        verify(repository).finish(userId, date, false, false);
    }

    @Test
    void registeringRejectsTokensThatAreNotExpoTokens() {
        ApiException invalid = assertThrows(ApiException.class,
                () -> service.registerDevice(new ReminderService.DeviceRequest("hola", "android", ZONE)));
        assertEquals(HttpStatus.BAD_REQUEST, invalid.status());

        when(repository.findSettings(userId)).thenReturn(Optional.empty());
        ReminderService.SettingsResponse settings =
                service.registerDevice(new ReminderService.DeviceRequest("ExponentPushToken[abcdefghijkl]", "android", ZONE));
        verify(repository).saveDevice(userId, "ExponentPushToken[abcdefghijkl]", "android");
        verify(repository).touchTimeZone(userId, ZONE);
        assertTrue(settings.enabled());
        assertEquals("16:00", settings.sendAt());
    }

    @Test
    void settingsValidateTimeAndZone() {
        when(repository.findSettings(userId)).thenReturn(Optional.empty());
        assertThrows(ApiException.class, () -> service.updateSettings(new ReminderService.SettingsRequest(true, "25:00", null)));
        assertThrows(ApiException.class, () -> service.updateSettings(new ReminderService.SettingsRequest(true, null, "Marte/Base")));

        ReminderService.SettingsResponse saved = service.updateSettings(new ReminderService.SettingsRequest(false, "07:30", ZONE));
        assertFalse(saved.enabled());
        assertEquals("07:30", saved.trainingTime());
        assertEquals("06:30", saved.sendAt());
    }

    @Test
    void expoTicketsTellWhichTokensAreGone() throws Exception {
        var response = new ObjectMapper().readTree("""
                {"data":[{"status":"ok","id":"1"},
                         {"status":"error","message":"gone","details":{"error":"DeviceNotRegistered"}},
                         {"status":"error","message":"rate","details":{"error":"MessageRateExceeded"}}]}""");
        ExpoPushClient.Result result = ExpoPushClient.parse(List.of("a", "b", "c"), response);
        assertEquals(List.of("a"), result.delivered());
        assertEquals(List.of("b"), result.invalid());
    }
}

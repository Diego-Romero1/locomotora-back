package com.locomotora.demo.ai.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.locomotora.demo.ai.client.AiModelClient;
import com.locomotora.demo.ai.client.AiModelClient.Completion;
import com.locomotora.demo.ai.client.AiModelClient.StopReason;
import com.locomotora.demo.ai.client.AiUnavailableException;
import com.locomotora.demo.ai.config.AiModelCatalog;
import com.locomotora.demo.ai.config.AiProperties;
import com.locomotora.demo.ai.dto.CoachTipResponse;
import com.locomotora.demo.ai.repository.AiContextRepository;
import com.locomotora.demo.ai.repository.AiRepository;
import com.locomotora.demo.ai.repository.AiRepository.ModelChoice;
import com.locomotora.demo.ai.repository.CoachTipRepository;
import com.locomotora.demo.routine.dto.ExerciseResponse;
import com.locomotora.demo.routine.dto.RoutineDayResponse;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.dto.TodayResponse;
import com.locomotora.demo.routine.service.TrainingService;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/** D3: consejo del coach para el dia de descanso. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CoachTipServiceTest {
    private static final String QWEN = "qwen/qwen3.8-27b";
    private static final String TIP = """
            {"headline":"Hoy recargas para las piernas de mañana",
             "points":[{"topic":"MOBILITY","text":"Camina **30 min** suave y estira caderas."},
                       {"topic":"FOOD","text":"Come unos **140 g de proteína** repartidos en 4 comidas."}]}""";

    private final UUID userId = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private final String legs = "00000000-0000-0000-0000-000000000103";
    // Martes 15 dic 2026, 15:00 en UTC.
    private final Instant now = Instant.parse("2026-12-15T15:00:00Z");
    private final LocalDate date = LocalDate.of(2026, 12, 15);
    private final List<AiModelClient.Request> requests = new ArrayList<>();

    @Mock
    private AiModelClient client;
    @Mock
    private AiRepository aiRepository;
    @Mock
    private AiContextRepository contextRepository;
    @Mock
    private CoachTipRepository tipRepository;
    @Mock
    private TrainingService trainingService;

    private CoachTipService service;

    @BeforeEach
    void setUp() {
        AiProperties properties = AiProperties.withKey("gsk-test", "");
        AiSettingsService settings = new AiSettingsService(new AiModelCatalog(properties), properties, aiRepository, client);
        service = new CoachTipService(client, settings, properties, aiRepository, contextRepository, tipRepository, trainingService);
        when(client.isConfigured()).thenReturn(true);
        when(aiRepository.findModelChoice(userId)).thenReturn(new ModelChoice(null, null));
        when(contextRepository.load(userId)).thenReturn(new UserContext(UserContext.Profile.EMPTY, 80.0,
                List.of("BUILD_MUSCLE"), List.of(), List.of(), List.of("VEGETARIAN"), List.of(), 6, List.of()));
        when(tipRepository.findContent(userId, date, "REST")).thenReturn(Optional.empty());
        when(tipRepository.claimAttempt(eq(userId), eq(date), eq("REST"), any(), any())).thenReturn(true);
        TestingAuthenticationToken authentication = new TestingAuthenticationToken(userId.toString(), null);
        authentication.setAuthenticated(true);
        SecurityContextHolder.getContext().setAuthentication(authentication);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private TodayResponse today(String status) {
        RoutineResponse routine = new RoutineResponse(
                "r1", "Fuerza 3 días", null, null, null, 60, 3, null, null, null, "MANUAL", false, null,
                List.of(new RoutineDayResponse(legs, 1, "Piernas", null,
                        List.of(new ExerciseResponse("e1", "x1", "Sentadilla", 4, 8, null, null, 120, null, null, null)),
                        List.of(3))),
                List.of());
        TodayResponse.Plan plan = new TodayResponse.Plan(status, null, null, null, false, false, List.of(),
                new TodayResponse.PlanDay(legs, "2026-12-16"), List.of());
        return new TodayResponse(routine, legs,
                new TodayResponse.Week("2026-12-14", List.of("2026-12-14"), 3,
                        List.of(new TodayResponse.WeekSession("2026-12-14", "d0", "Pecho"))),
                0, null, null, plan);
    }

    private void modelAnswers(String text) {
        when(client.complete(any())).thenAnswer(call -> {
            requests.add(call.getArgument(0));
            return new Completion(text, QWEN, StopReason.END, 300, 80);
        });
    }

    @Test
    void restDayGetsAPersonalTipOnceAndStoresIt() {
        when(trainingService.today("UTC", now)).thenReturn(today("REST"));
        modelAnswers(TIP);

        CoachTipResponse tip = service.restTip("UTC", now);

        assertEquals("READY", tip.status());
        assertEquals("Hoy recargas para las piernas de mañana", tip.headline());
        assertEquals(List.of("MOBILITY", "FOOD"), tip.points().stream().map(CoachTipResponse.Point::topic).toList());
        String message = requests.get(0).turns().get(0).text();
        assertTrue(message.contains("Hoy es martes"));
        assertTrue(message.contains("ganar músculo"));
        assertTrue(message.contains("vegetariano"));
        assertTrue(message.contains("Próximo entrenamiento: Piernas, mañana (Sentadilla)"));
        assertTrue(message.contains("Pecho (lunes)"));
        verify(tipRepository).saveContent(eq(userId), eq(date), eq("REST"), anyString(), eq(QWEN));
        verify(aiRepository).recordUsage(userId, "DAILY_TIP", QWEN, 300, 80);
    }

    @Test
    void aStoredTipIsReturnedWithoutCallingTheModel() {
        when(tipRepository.findContent(userId, date, "REST")).thenReturn(Optional.of(TIP));

        CoachTipResponse tip = service.restTip("UTC", now);

        assertEquals("READY", tip.status());
        verify(client, never()).complete(any());
        verify(trainingService, never()).today(any(), any());
    }

    @Test
    void noTipWhenTodayIsATrainingDay() {
        when(trainingService.today("UTC", now)).thenReturn(today("TRAIN"));

        assertEquals("NOT_REST", service.restTip("UTC", now).status());
        verify(client, never()).complete(any());
    }

    @Test
    void whenTheModelFailsThereIsNoFixedText() {
        when(trainingService.today("UTC", now)).thenReturn(today("REST"));
        when(client.complete(any())).thenThrow(new AiUnavailableException("rate limited", 429, 30L));

        CoachTipResponse tip = service.restTip("UTC", now);

        assertEquals("UNAVAILABLE", tip.status());
        assertEquals(null, tip.headline());
        assertTrue(tip.points().isEmpty());
        verify(tipRepository, never()).saveContent(any(), any(), any(), any(), any());
    }

    @Test
    void aRecentFailedAttemptIsNotRetriedYet() {
        when(trainingService.today("UTC", now)).thenReturn(today("REST"));
        when(tipRepository.claimAttempt(eq(userId), eq(date), eq("REST"), any(), any())).thenReturn(false);

        assertEquals("UNAVAILABLE", service.restTip("UTC", now).status());
        verify(client, never()).complete(any());
    }

    @Test
    void withoutAiConfiguredThereIsNoTip() {
        when(trainingService.today("UTC", now)).thenReturn(today("REST"));
        when(client.isConfigured()).thenReturn(false);

        assertEquals("UNAVAILABLE", service.restTip("UTC", now).status());
        verify(tipRepository, never()).claimAttempt(any(), any(), any(), any(), any());
    }

    @Test
    void preWorkoutTipIsWrittenOnceForTheDayAndStored() {
        TodayResponse today = today("TRAIN");
        RoutineDayResponse day = today.routine().days().get(0);
        when(tipRepository.findTip(userId, date, "PRE_WORKOUT")).thenReturn(Optional.empty());
        when(tipRepository.claimAttempt(eq(userId), eq(date), eq("PRE_WORKOUT"), eq(UUID.fromString(legs)), any())).thenReturn(true);
        modelAnswers("{\"text\":\"Come **arroz con pollo** unas 2 horas antes y toma medio litro de agua.\"}");

        Optional<String> tip = service.preWorkoutTip(userId, date, today.routine(), day, java.time.LocalTime.of(19, 0), true);

        assertEquals(Optional.of("Come arroz con pollo unas 2 horas antes y toma medio litro de agua."), tip);
        assertTrue(requests.get(0).turns().get(0).text().contains("Hoy entrena Piernas de la rutina Fuerza 3 días a las 19:00"));
        verify(tipRepository).saveContent(eq(userId), eq(date), eq("PRE_WORKOUT"), anyString(), eq(QWEN));
    }

    @Test
    void aPreWorkoutTipForAnotherDayIsNotUsed() {
        TodayResponse today = today("TRAIN");
        when(tipRepository.findTip(userId, date, "PRE_WORKOUT"))
                .thenReturn(Optional.of(new CoachTipRepository.StoredTip(UUID.randomUUID(), "{\"text\":\"Consejo de otro día de rutina.\"}")));

        assertEquals(Optional.empty(),
                service.preWorkoutTip(userId, date, today.routine(), today.routine().days().get(0), java.time.LocalTime.of(19, 0), true));
        verify(client, never()).complete(any());
    }

    @Test
    void withoutAiThePreWorkoutNoticeHasNoTip() {
        TodayResponse today = today("TRAIN");
        when(tipRepository.findTip(userId, date, "PRE_WORKOUT")).thenReturn(Optional.empty());
        when(tipRepository.claimAttempt(any(), any(), any(), any(), any())).thenReturn(true);
        when(client.complete(any())).thenThrow(new AiUnavailableException("limit", 429, 60L));

        assertEquals(Optional.empty(),
                service.preWorkoutTip(userId, date, today.routine(), today.routine().days().get(0), java.time.LocalTime.of(19, 0), true));
        verify(tipRepository, never()).saveContent(any(), any(), any(), any(), any());
    }

    @Test
    void anIncompleteAnswerIsDiscarded() {
        assertEquals("UNAVAILABLE", CoachTipService.parse("{\"headline\":\"Hola\",\"points\":[{\"topic\":\"FOOD\",\"text\":\"x\"}]}",
                "REST", "2026-12-15").status());
        CoachTipResponse unknownTopic = CoachTipService.parse(
                "{\"headline\":\"Hola\",\"points\":[{\"topic\":\"PIZZA\",\"text\":\"a\"},{\"topic\":\"food\",\"text\":\"b\"}]}",
                "REST", "2026-12-15");
        assertEquals(List.of("REST", "FOOD"), unknownTopic.points().stream().map(CoachTipResponse.Point::topic).toList());
    }
}

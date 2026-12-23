package com.locomotora.demo.progress.insights;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.locomotora.demo.progress.insights.TrainingInsights.MuscleSets;
import com.locomotora.demo.progress.insights.TrainingInsights.MuscleShare;
import com.locomotora.demo.progress.insights.TrainingInsights.MuscleVolume;
import com.locomotora.demo.progress.insights.TrainingInsights.PeriodExercise;
import com.locomotora.demo.progress.insights.TrainingInsights.PeriodInsights;
import com.locomotora.demo.progress.insights.TrainingInsights.Progress;
import com.locomotora.demo.progress.insights.TrainingInsights.ProgressKind;
import com.locomotora.demo.progress.insights.TrainingInsights.SessionInput;
import com.locomotora.demo.progress.insights.TrainingInsights.SetInput;
import com.locomotora.demo.progress.insights.TrainingInsights.VolumeBand;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

/** Casos compartidos con la app (insights-fixtures.json): las dos implementaciones deben dar lo mismo. */
class TrainingInsightsTest {
    private static final ObjectMapper JSON = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            // Los casos traen el nombre del ejercicio para leerlos; el calculo no lo usa.
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    private static final JsonNode FIXTURES = load();
    private static final double TOLERANCE = FIXTURES.get("tolerance").asDouble();

    @TestFactory
    Stream<DynamicTest> analyzesSharedSessions() {
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonNode session : FIXTURES.get("sessions")) {
            tests.add(DynamicTest.dynamicTest(session.get("name").asText(), () -> {
                SessionInput input = JSON.treeToValue(session.get("input"), SessionInput.class);
                assertSame(session.get("expected"), JSON.valueToTree(TrainingInsights.analyze(input)), "");
            }));
        }
        return tests.stream();
    }

    @Test
    void weeklyGuideAndAverages() {
        for (JsonNode item : FIXTURES.get("bands")) {
            assertThat(TrainingInsights.weeklyBand(item.get("sets").asDouble())).as(item.toString())
                    .isEqualTo(VolumeBand.valueOf(item.get("band").asText()));
        }
        for (JsonNode item : FIXTURES.get("weeklyAverages")) {
            assertThat(TrainingInsights.weeklyAverage(item.get("sets").asDouble(), item.get("days").asInt()))
                    .as(item.toString()).isCloseTo(item.get("average").asDouble(), within());
        }
    }

    private static final List<MuscleShare> CHEST =
            List.of(new MuscleShare("Pecho", 1), new MuscleShare("Tríceps", 0.5));

    private static List<SetInput> sets(double kg, int... reps) {
        return java.util.Arrays.stream(reps).mapToObj(value -> new SetInput(kg, value, null)).toList();
    }

    private static Progress periodProgress(Double best, List<SetInput> before, List<List<SetInput>> sessions) {
        var result = TrainingInsights.analyzePeriod(7, List.of(
                new PeriodExercise("1", "Press", CHEST, best, before, sessions)));
        return result.progress().isEmpty() ? null : result.progress().get(0).progress();
    }

    @Test
    void periodKeepsTheBestSessionAgainstWhatYouHadBefore() {
        // Antes: 72,5 × 8 (91,8 estimados). La segunda sesion fue floja, pero la primera supero la marca.
        assertThat(periodProgress(91.83, sets(72.5, 8, 8), List.of(sets(75, 8, 7), sets(70, 8, 8))))
                .isEqualTo(new Progress(ProgressKind.RECORD, 75, 8, 72.5, 8, 2.5, 0));
        // Mas peso con las mismas repeticiones, sin llegar a la marca de siempre.
        assertThat(periodProgress(120.0, sets(57.5, 12), List.of(sets(57.5, 12), sets(60, 12, 10))))
                .isEqualTo(new Progress(ProgressKind.WEIGHT, 60, 12, 57.5, 12, 2.5, 0));
        // Mismo peso: cuentan las repeticiones de la misma cantidad de series.
        assertThat(periodProgress(120.0, sets(65, 10, 9, 8), List.of(sets(65, 10, 9, 9, 9), sets(65, 10, 10, 9))))
                .isEqualTo(new Progress(ProgressKind.REPS, 65, 10, 65.0, 10, 0, 2));
        assertThat(periodProgress(120.0, sets(65, 10, 10), List.of(sets(60, 10), sets(65, 8, 8))).kind())
                .isEqualTo(ProgressKind.LESS);
        assertThat(periodProgress(null, null, List.of(sets(0, 0)))).isNull();
    }

    @Test
    void exerciseStartedInThePeriodComparesWithItsFirstSession() {
        assertThat(periodProgress(null, null, List.of(sets(60, 8)))).isEqualTo(
                new Progress(ProgressKind.FIRST_TIME, 60, 8, null, null, 0, 0));
        assertThat(periodProgress(null, null, List.of(sets(60, 8), sets(62.5, 8), sets(65, 8)))).isEqualTo(
                new Progress(ProgressKind.RECORD, 65, 8, 60.0, 8, 5, 0));
        assertThat(periodProgress(null, List.of(), List.of(sets(0, 8, 8), sets(0, 10, 9)))).isEqualTo(
                new Progress(ProgressKind.REPS, 0, 10, 0.0, 8, 0, 3));
    }

    @Test
    void periodAddsEverySessionAndPutsImprovementsFirst() {
        var row = new PeriodExercise("2", "Remo", List.of(new MuscleShare("Espalda", 1)), 100.0, sets(65, 10),
                List.of(sets(65, 10, 10, 10)));
        var press = new PeriodExercise("1", "Press", CHEST, 91.83, sets(72.5, 8), List.of(sets(75, 8, 8), sets(70, 8)));
        var fresh = new PeriodExercise("3", "Fondos", CHEST, null, null, List.of(sets(0, 12)));

        PeriodInsights result = TrainingInsights.analyzePeriod(9, List.of(row, fresh, press));

        assertThat(result.days()).isEqualTo(9);
        assertThat(result.muscleSets()).containsExactly(
                new MuscleSets("Pecho", 4, 0, 4), new MuscleSets("Espalda", 3, 0, 3), new MuscleSets("Tríceps", 0, 2, 2));
        assertThat(result.muscleVolume()).containsExactly(
                new MuscleVolume("Espalda", 1950), new MuscleVolume("Pecho", 1760));
        assertThat(result.progress()).extracting(change -> change.name() + " " + change.progress().kind() + " " + change.sessions())
                .containsExactly("Press RECORD 2", "Remo SAME 1", "Fondos FIRST_TIME 1");
        assertThat(result.improved()).isEqualTo(1);
        assertThat(result.compared()).isEqualTo(2);
        assertThat(TrainingInsights.analyzePeriod(0, List.of()))
                .isEqualTo(new PeriodInsights(0, List.of(), List.of(), List.of(), 0, 0));
    }

    /** Compara todo el resultado, campo por campo; los numeros, con tolerancia. */
    private static void assertSame(JsonNode expected, JsonNode actual, String path) {
        if (expected.isNumber()) {
            assertThat(actual.isNumber()).as(path + " es numero").isTrue();
            assertThat(actual.asDouble()).as(path).isCloseTo(expected.asDouble(), within());
        } else if (expected.isArray()) {
            assertThat(actual.size()).as(path + " tamano").isEqualTo(expected.size());
            for (int i = 0; i < expected.size(); i++) {
                assertSame(expected.get(i), actual.get(i), path + "[" + i + "]");
            }
        } else if (expected.isObject()) {
            assertThat(actual.fieldNames()).toIterable().as(path + " campos")
                    .containsExactlyInAnyOrderElementsOf(expected::fieldNames);
            expected.fieldNames().forEachRemaining(name -> assertSame(expected.get(name), actual.get(name), path + "." + name));
        } else {
            assertThat(actual).as(path).isEqualTo(expected);
        }
    }

    private static org.assertj.core.data.Offset<Double> within() {
        return org.assertj.core.data.Offset.offset(TOLERANCE);
    }

    private static JsonNode load() {
        try (InputStream stream = TrainingInsightsTest.class.getResourceAsStream("/insights/insights-fixtures.json")) {
            return new ObjectMapper().readTree(stream);
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}

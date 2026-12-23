package com.locomotora.demo.progress.insights;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.locomotora.demo.progress.insights.TrainingInsights.SessionInput;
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

package com.locomotora.demo.ai.dto;

import java.util.List;

/**
 * Consejo del coach del dia. {@code status}: READY (hay consejo), UNAVAILABLE (sin IA, sin cupo o fallo: la app
 * no muestra texto fijo en su lugar) o NOT_REST (hoy no es dia de descanso). {@code points}: de 2 a 3 ideas, cada
 * una con su tema (REST, SLEEP, FOOD, HYDRATION, MOBILITY).
 */
public record CoachTipResponse(String status, String kind, String date, String headline, List<Point> points) {
    public record Point(String topic, String text) {
    }

    public static CoachTipResponse unavailable(String kind, String date) {
        return new CoachTipResponse("UNAVAILABLE", kind, date, null, List.of());
    }
}

package com.locomotora.demo.routine.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import java.util.List;

public record RoutineDayRequest(
        String id,
        @Min(1) Integer dayIndex,
        String title,
        String focus,
        List<@Valid ExerciseRequest> exercises,
        /** Dias de la semana en que se hace (1 = lunes ... 7 = domingo). Vacio o null: sin dia fijo. */
        List<Integer> weekdays
) {
    public RoutineDayRequest(String id, Integer dayIndex, String title, String focus, List<ExerciseRequest> exercises) {
        this(id, dayIndex, title, focus, exercises, List.of());
    }
}

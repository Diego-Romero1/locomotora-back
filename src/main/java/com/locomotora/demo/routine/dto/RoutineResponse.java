package com.locomotora.demo.routine.dto;

import java.util.List;

/**
 * Rutina con sus dias. Los ultimos cuatro campos (R2, R5) solo vienen en las rutinas del usuario:
 * {@code current} = es la rutina de Hoy; {@code lastTrainedAt} = ultima sesion de la rutina;
 * {@code nextDayId} = dia que toca (primero que falta en la vuelta);
 * {@code roundStartedAt} = primer entrenamiento de la vuelta actual, o null si todavia no empezo.
 */
public record RoutineResponse(
        String id,
        String title,
        String description,
        String objective,
        String difficulty,
        Integer estimatedDurationMinutes,
        Integer daysPerWeek,
        String categoryId,
        String categoryName,
        String routineSplit,
        String source,
        boolean isTemplate,
        String templateKey,
        List<RoutineDayResponse> days,
        List<ExerciseResponse> exercises,
        boolean current,
        String lastTrainedAt,
        String nextDayId,
        String roundStartedAt,
        /** D4: con dias de la semana, que toca hoy en esta rutina (como en Hoy); null si sigue las vueltas. */
        TodayResponse.Plan plan,
        /** T2: solo en las plantillas globales: donde se hacen y que se ajusto para el usuario. */
        TemplateInfo template
) {
    public RoutineResponse(String id, String title, String description, String objective, String difficulty,
                           Integer estimatedDurationMinutes, Integer daysPerWeek, String categoryId, String categoryName,
                           String routineSplit, String source, boolean isTemplate, String templateKey,
                           List<RoutineDayResponse> days, List<ExerciseResponse> exercises) {
        this(id, title, description, objective, difficulty, estimatedDurationMinutes, daysPerWeek, categoryId,
                categoryName, routineSplit, source, isTemplate, templateKey, days, exercises, false, null, null, null, null,
                null);
    }

    public RoutineResponse withTraining(boolean isCurrent, String lastTrained, String nextDay, String roundStart,
                                        List<RoutineDayResponse> trainedDays, TodayResponse.Plan dayPlan) {
        return new RoutineResponse(id, title, description, objective, difficulty, estimatedDurationMinutes, daysPerWeek,
                categoryId, categoryName, routineSplit, source, isTemplate, templateKey, trainedDays, exercises,
                isCurrent, lastTrained, nextDay, roundStart, dayPlan, template);
    }

    public RoutineResponse withTemplate(TemplateInfo info) {
        return new RoutineResponse(id, title, description, objective, difficulty, estimatedDurationMinutes, daysPerWeek,
                categoryId, categoryName, routineSplit, source, isTemplate, templateKey, days, exercises, current,
                lastTrainedAt, nextDayId, roundStartedAt, plan, info);
    }
}

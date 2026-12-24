package com.locomotora.demo.routine.template;

import java.util.List;

/** Lo que hay que saber de un ejercicio del catalogo para decidir si entra en la rutina de alguien. */
public record TemplateExercise(
        String id,
        String name,
        String equipment,
        String primaryMuscleGroup,
        String difficulty,
        String exerciseType,
        List<String> stressZones,
        String measure
) {
}

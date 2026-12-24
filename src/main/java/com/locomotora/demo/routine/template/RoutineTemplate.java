package com.locomotora.demo.routine.template;

import java.util.List;
import java.util.UUID;

/** Plantilla global con sus dias. Tambien representa el resultado de adaptarla. */
public record RoutineTemplate(
        UUID id,
        String key,
        String title,
        String description,
        String objective,
        String difficulty,
        String split,
        String place,
        String focus,
        UUID categoryId,
        String categoryName,
        List<Day> days
) {
    public record Day(UUID id, int index, String title, String focus, List<Item> items) {
        /** La misma cuenta que el editor de la app: 40 s por serie mas el descanso, y 1 min por ejercicio. */
        public int minutes() {
            return Math.round(items.stream().mapToInt(item -> item.sets() * (40 + item.restSeconds()) + 60).sum() / 60f);
        }
    }

    /** {@code id} = fila de routine_exercises; {@code notes} se pierde al reemplazar: hablaba del ejercicio original. */
    public record Item(UUID id, TemplateExercise exercise, int sets, Integer repsMin, Integer repsMax, Integer targetReps,
                       int restSeconds, String notes) {
        Item withExercise(TemplateExercise other) {
            // Al pasar entre repeticiones y segundos el rango no se traduce: se usa uno propio de la unidad.
            boolean sameMeasure = other.measure().equals(exercise.measure());
            boolean seconds = "SECONDS".equals(other.measure());
            return new Item(id, other, sets,
                    sameMeasure ? repsMin : Integer.valueOf(seconds ? 20 : 10),
                    sameMeasure ? repsMax : Integer.valueOf(seconds ? 40 : 15),
                    sameMeasure ? targetReps : null, restSeconds, null);
        }

        Item withSets(int value) {
            return new Item(id, exercise, value, repsMin, repsMax, targetReps, restSeconds, notes);
        }
    }

    public RoutineTemplate withDays(List<Day> newDays) {
        return new RoutineTemplate(id, key, title, description, objective, difficulty, split, place, focus, categoryId,
                categoryName, newDays);
    }

    /** Minutos del dia mas largo. */
    public int longestDayMinutes() {
        return days.stream().mapToInt(Day::minutes).max().orElse(0);
    }

    /** Lo que se muestra: el dia mas largo, redondeado hacia arriba a 5. */
    public int roundedMinutes() {
        return (longestDayMinutes() + 4) / 5 * 5;
    }
}

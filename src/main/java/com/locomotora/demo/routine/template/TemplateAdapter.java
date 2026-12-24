package com.locomotora.demo.routine.template;

import com.locomotora.demo.routine.template.RoutineTemplate.Day;
import com.locomotora.demo.routine.template.RoutineTemplate.Item;
import com.locomotora.demo.routine.template.TemplateChange.Kind;
import com.locomotora.demo.routine.template.TemplateChange.Reason;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ajusta una plantilla por dentro: cambia lo que el usuario no puede hacer (equipo, lesiones, salud) por el
 * mismo movimiento con lo que tiene y recorta los dias que no entran en su tiempo.
 */
public final class TemplateAdapter {
    private static final int MIN_EXERCISES = 4;
    private static final int MIN_SETS = 2;
    /** Pasarse un 10% del tiempo no justifica recortar. */
    private static final double TOLERANCE = 1.1;

    private final SwapCatalog swaps;
    private final TemplateRules rules;

    public TemplateAdapter(SwapCatalog swaps) {
        this.swaps = swaps;
        this.rules = new TemplateRules(swaps);
    }

    public record Result(RoutineTemplate template, List<TemplateChange> changes) {
    }

    /** @param catalog datos de los ejercicios de {@link SwapCatalog#exerciseNames()}, por nombre. */
    public Result adapt(RoutineTemplate template, TemplateProfile profile, Map<String, TemplateExercise> catalog) {
        List<TemplateChange> changes = new ArrayList<>();
        List<Day> days = template.days().stream()
                .map(day -> trim(swapDay(day, profile, catalog, changes), profile.sessionMinutes(), changes))
                .toList();
        return new Result(template.withDays(days), List.copyOf(changes));
    }

    private Day swapDay(Day day, TemplateProfile profile, Map<String, TemplateExercise> catalog, List<TemplateChange> changes) {
        Set<String> used = new HashSet<>();
        day.items().stream()
                .filter(item -> rules.blocker(item.exercise(), profile) == null)
                .forEach(item -> used.add(item.exercise().name()));
        List<Item> items = new ArrayList<>();
        for (Item item : day.items()) {
            Reason reason = rules.blocker(item.exercise(), profile);
            if (reason == null) {
                items.add(item);
                continue;
            }
            TemplateExercise other = replacement(item.exercise(), profile, catalog, used);
            if (other == null) {
                changes.add(new TemplateChange(day.index(), Kind.REMOVED, reason, item.exercise().name(), null));
                continue;
            }
            used.add(other.name());
            items.add(item.withExercise(other));
            changes.add(new TemplateChange(day.index(), Kind.SWAPPED, reason, item.exercise().name(), other.name()));
        }
        return new Day(day.id(), day.index(), day.title(), day.focus(), items);
    }

    private TemplateExercise replacement(TemplateExercise exercise, TemplateProfile profile,
                                         Map<String, TemplateExercise> catalog, Set<String> used) {
        return swaps.candidatesFor(exercise).stream()
                .flatMap(List::stream)
                .filter(name -> !used.contains(name))
                .map(catalog::get)
                .filter(candidate -> candidate != null && rules.canOffer(candidate, profile))
                .findFirst()
                .orElse(null);
    }

    /** Primero salen los accesorios del final (quedan al menos cuatro) y despues series, de a una. */
    private static Day trim(Day day, Integer sessionMinutes, List<TemplateChange> changes) {
        if (sessionMinutes == null) {
            return day;
        }
        double limit = sessionMinutes * TOLERANCE;
        List<Item> items = new ArrayList<>(day.items());
        Day current = day;
        while (current.minutes() > limit && items.size() > MIN_EXERCISES) {
            Item removed = items.remove(items.size() - 1);
            changes.add(new TemplateChange(day.index(), Kind.REMOVED, Reason.TIME, removed.exercise().name(), null));
            current = withItems(day, items);
        }
        Set<String> shortened = new HashSet<>();
        while (current.minutes() > limit) {
            int target = -1;
            for (int index = 0; index < items.size(); index++) {
                int sets = items.get(index).sets();
                if (sets > MIN_SETS && (target < 0 || sets >= items.get(target).sets())) {
                    target = index;
                }
            }
            if (target < 0) {
                break;
            }
            Item item = items.get(target);
            items.set(target, item.withSets(item.sets() - 1));
            if (shortened.add(item.exercise().name())) {
                changes.add(new TemplateChange(day.index(), Kind.FEWER_SETS, Reason.TIME, item.exercise().name(), null));
            }
            current = withItems(day, items);
        }
        return current;
    }

    private static Day withItems(Day day, List<Item> items) {
        return new Day(day.id(), day.index(), day.title(), day.focus(), List.copyOf(items));
    }
}

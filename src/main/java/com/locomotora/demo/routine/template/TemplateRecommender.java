package com.locomotora.demo.routine.template;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Ordena las plantillas para un perfil: cada una junta puntos en contra y gana la de menos. Nunca ofrece una
 * de nivel superior, ni una con foco que el usuario no eligio.
 */
public final class TemplateRecommender {
    private static final int OTHER_GOAL = 70;
    private static final int UNDOABLE_EXERCISES = 60;
    private static final int EXTRA_DAY = 14;
    private static final int MISSING_DAY = 8;
    private static final int LOWER_LEVEL = 12;
    private static final int UNUSED_PLACE = 10;
    private static final int OTHER_SPLIT = 8;
    private static final int NO_FOCUS = 25;

    /** Objetivos parecidos, del mas cercano al menos: cuestan 35 y 45. */
    private static final Map<String, List<String>> NEAR_GOALS = Map.of(
            "BUILD_MUSCLE", List.of("IMPROVE_STRENGTH", "GENERAL_FITNESS"),
            "IMPROVE_STRENGTH", List.of("BUILD_MUSCLE", "GENERAL_FITNESS"),
            "LOSE_WEIGHT", List.of("GENERAL_FITNESS", "IMPROVE_ENDURANCE"),
            "GENERAL_FITNESS", List.of("BUILD_MUSCLE", "LOSE_WEIGHT"),
            "IMPROVE_ENDURANCE", List.of("GENERAL_FITNESS", "LOSE_WEIGHT"));
    private static final List<String> PLACES = List.of("HOME_NONE", "HOME_EQUIPPED", "BASIC_GYM", "FULL_GYM");

    private final TemplateRules rules;

    public TemplateRecommender(SwapCatalog swaps) {
        this.rules = new TemplateRules(swaps);
    }

    /** De la mas a la menos indicada. */
    public List<RoutineTemplate> rank(List<RoutineTemplate> templates, TemplateProfile profile) {
        record Scored(RoutineTemplate template, int points) {
        }
        return templates.stream()
                .filter(template -> TemplateProfile.rank(template.difficulty()) <= profile.levelRank())
                .filter(template -> template.focus() == null || profile.gluteFocus())
                .filter(template -> !template.days().isEmpty())
                .map(template -> new Scored(template, points(template, profile)))
                .sorted(Comparator.comparingInt(Scored::points).thenComparing(scored -> scored.template().key()))
                .map(Scored::template)
                .toList();
    }

    /**
     * Las primeras para elegir. La mas indicada va siempre primera; entre las demas, antes las escritas para donde
     * entrena: a quien esta en casa no se le ofrece "Gimnasio" si hay otras, aunque se pueda adaptar.
     */
    public List<RoutineTemplate> suggest(List<RoutineTemplate> templates, TemplateProfile profile, int limit) {
        List<RoutineTemplate> ranked = rank(templates, profile);
        return Stream.concat(
                        ranked.stream().limit(1),
                        ranked.stream().skip(1).sorted(Comparator.comparing(template -> !fitsPlace(template, profile))))
                .limit(limit)
                .toList();
    }

    private static boolean fitsPlace(RoutineTemplate template, TemplateProfile profile) {
        return "HOME_KETTLEBELL".equals(template.place())
                ? profile.equipment().contains("KETTLEBELLS")
                : PLACES.indexOf(template.place()) <= PLACES.indexOf(profile.place());
    }

    int points(RoutineTemplate template, TemplateProfile profile) {
        int points = goalPoints(template.objective(), profile.goal());

        long total = template.days().stream().mapToLong(day -> day.items().size()).sum();
        long blocked = template.days().stream().flatMap(day -> day.items().stream())
                .filter(item -> rules.blocker(item.exercise(), profile) != null)
                .count();
        points += total == 0 ? UNDOABLE_EXERCISES : Math.round((float) UNDOABLE_EXERCISES * blocked / total);

        int extraDays = template.days().size() - profile.daysPerWeek();
        points += extraDays > 0 ? extraDays * EXTRA_DAY : -extraDays * MISSING_DAY;
        points += (profile.levelRank() - TemplateProfile.rank(template.difficulty())) * LOWER_LEVEL;
        points += placePoints(template.place(), profile);

        int minutes = template.longestDayMinutes();
        int available = profile.minutesOrDefault();
        points += minutes > available
                ? Math.min(20, Math.round((minutes - available) / 3f))
                : Math.min(6, Math.max(0, Math.round((available - minutes - 15) / 5f)));

        if (profile.preferredSplit() != null && !profile.preferredSplit().equals(template.split())) {
            points += OTHER_SPLIT;
        }
        if (profile.gluteFocus() && template.focus() == null) {
            points += NO_FOCUS;
        }
        return points;
    }

    private static int goalPoints(String objective, String goal) {
        if (goal.equals(objective)) {
            return 0;
        }
        int near = NEAR_GOALS.getOrDefault(goal, List.of()).indexOf(objective);
        return near < 0 ? OTHER_GOAL : 35 + near * 10;
    }

    /** Una rutina de casa en un gimnasio completo se puede hacer, pero desaprovecha lo que hay. */
    private static int placePoints(String place, TemplateProfile profile) {
        if ("HOME_KETTLEBELL".equals(place)) {
            if (!profile.equipment().contains("KETTLEBELLS")) {
                return UNDOABLE_EXERCISES;
            }
            return "HOME_EQUIPPED".equals(profile.place()) ? 0 : UNUSED_PLACE;
        }
        return Math.max(0, PLACES.indexOf(profile.place()) - PLACES.indexOf(place)) * UNUSED_PLACE;
    }
}

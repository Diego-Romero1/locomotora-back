package com.locomotora.demo.routine.template;

import com.locomotora.demo.ai.tools.ExerciseCatalogFilter;
import java.util.List;
import java.util.Set;

/**
 * Lo que el usuario puede y quiere, ya normalizado. {@code cautious}: menor de 18 o con alguna condicion de
 * salud; {@code level} ya viene un nivel mas abajo en ese caso.
 *
 * @param sessionMinutes null = no lo cargo: no se recorta nada.
 */
public record TemplateProfile(
        String goal,
        String level,
        int daysPerWeek,
        Integer sessionMinutes,
        String preferredSplit,
        boolean gluteFocus,
        List<String> equipment,
        String location,
        Set<String> injuredZones,
        boolean cautious
) {
    private static final int DEFAULT_MINUTES = 60;

    int minutesOrDefault() {
        return sessionMinutes == null ? DEFAULT_MINUTES : sessionMinutes;
    }

    int levelRank() {
        return rank(level);
    }

    /** Equipo del catalogo que puede usar; null = no lo cargo, vale todo. */
    Set<String> allowedEquipment() {
        return ExerciseCatalogFilter.allowedEquipment(equipment);
    }

    /** Lugar segun el equipo que marco; sin equipo cargado, el lugar del perfil o un gimnasio. */
    String place() {
        if (equipment.isEmpty()) {
            return location == null ? "FULL_GYM" : location;
        }
        if (equipment.contains("MACHINES")) {
            return "FULL_GYM";
        }
        if (equipment.contains("BARBELL")) {
            return "BASIC_GYM";
        }
        return equipment.stream().anyMatch(item -> !"BODYWEIGHT".equals(item)) ? "HOME_EQUIPPED" : "HOME_NONE";
    }

    /** En un gimnasio se da por hecho que hay banco, barra de dominadas y paralelas. */
    boolean trainsAtGym() {
        String where = location == null ? place() : location;
        return where.endsWith("_GYM");
    }

    static int rank(String difficulty) {
        return switch (difficulty == null ? "" : difficulty) {
            case "ADVANCED" -> 2;
            case "INTERMEDIATE" -> 1;
            default -> 0;
        };
    }
}

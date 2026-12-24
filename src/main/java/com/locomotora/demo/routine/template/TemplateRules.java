package com.locomotora.demo.routine.template;

import java.util.Set;

/** Si alguien puede hacer un ejercicio, y si no, por que. */
final class TemplateRules {
    private final SwapCatalog swaps;

    TemplateRules(SwapCatalog swaps) {
        this.swaps = swaps;
    }

    /** Motivo para sacar un ejercicio de la plantilla, o null si puede quedarse. */
    TemplateChange.Reason blocker(TemplateExercise exercise, TemplateProfile profile) {
        Set<String> allowed = profile.allowedEquipment();
        String equipment = exercise.equipment();
        if (allowed != null && equipment != null && !equipment.isBlank() && !allowed.contains(equipment)) {
            return TemplateChange.Reason.EQUIPMENT;
        }
        // En casa con equipo puede haber barra o paralelas y la rutina lo avisa; un banco no se da por hecho, y sin
        // equipo no se da por hecho nada.
        String support = profile.trainsAtGym() ? null : swaps.supportOf(exercise.name());
        if (support != null && ("BENCH".equals(support) || "HOME_NONE".equals(profile.place()))) {
            return TemplateChange.Reason.EQUIPMENT;
        }
        if (exercise.stressZones().stream().anyMatch(profile.injuredZones()::contains)) {
            return TemplateChange.Reason.INJURY;
        }
        if (profile.cautious() && "PLYOMETRICS".equals(exercise.exerciseType())) {
            return TemplateChange.Reason.HEALTH;
        }
        return null;
    }

    /** Para ofrecer un reemplazo se es mas estricto: tampoco puede superar su nivel ni pedir un apoyo en casa. */
    boolean canOffer(TemplateExercise exercise, TemplateProfile profile) {
        return blocker(exercise, profile) == null
                && TemplateProfile.rank(exercise.difficulty()) <= profile.levelRank()
                && (profile.trainsAtGym() || swaps.supportOf(exercise.name()) == null);
    }
}

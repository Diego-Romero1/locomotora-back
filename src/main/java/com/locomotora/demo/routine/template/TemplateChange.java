package com.locomotora.demo.routine.template;

/**
 * Un cambio al adaptar la plantilla, para mostrarlo en la vista previa.
 *
 * @param to ejercicio nuevo; solo en SWAPPED.
 */
public record TemplateChange(int dayIndex, Kind kind, Reason reason, String from, String to) {
    public enum Kind {
        SWAPPED, REMOVED, FEWER_SETS
    }

    public enum Reason {
        EQUIPMENT, INJURY, HEALTH, TIME
    }
}

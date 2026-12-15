package com.locomotora.demo.routine.model;

import java.sql.Array;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.stream.Collectors;

/** Dias de la semana de un dia de rutina: ISO, 1 = lunes ... 7 = domingo, sin repetir y en orden. */
public final class Weekdays {
    private Weekdays() {
    }

    /** Ordena y quita repetidos; null o vacio = sin dia fijo. Devuelve null si algun valor no es un dia. */
    public static List<Integer> normalize(Collection<Integer> values) {
        if (values == null || values.isEmpty()) {
            return List.of();
        }
        TreeSet<Integer> sorted = new TreeSet<>();
        for (Integer value : values) {
            if (value == null || value < 1 || value > 7) {
                return null;
            }
            sorted.add(value);
        }
        return List.copyOf(sorted);
    }

    /** Literal de arreglo de Postgres ("{1,3,5}") para usar con {@code CAST(? AS smallint[])}. */
    public static String literal(List<Integer> weekdays) {
        if (weekdays == null || weekdays.isEmpty()) {
            return "{}";
        }
        return weekdays.stream().map(String::valueOf).collect(Collectors.joining(",", "{", "}"));
    }

    public static List<Integer> read(Array array) throws SQLException {
        if (array == null) {
            return List.of();
        }
        Object raw = array.getArray();
        if (!(raw instanceof Object[] values)) {
            return List.of();
        }
        List<Integer> result = new ArrayList<>(values.length);
        for (Object value : values) {
            if (value instanceof Number number) {
                result.add(number.intValue());
            }
        }
        List<Integer> normalized = normalize(result);
        return normalized == null ? List.of() : normalized;
    }
}

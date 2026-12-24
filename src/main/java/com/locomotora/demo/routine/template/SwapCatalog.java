package com.locomotora.demo.routine.template;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Escaleras de reemplazo de {@code routine-swaps.tsv}: con que se cambia cada movimiento. */
public final class SwapCatalog {
    private static final String RESOURCE = "/routine-swaps.tsv";
    /** Cuantas escaleras vecinas se prueban antes de quitar el ejercicio. */
    private static final int MAX_LADDERS = 4;

    private final Map<String, List<String>> ladders = new LinkedHashMap<>();
    private final Map<String, String> neighbors = new HashMap<>();
    private final Map<String, String> home = new HashMap<>();
    private final Map<String, String> support = new HashMap<>();
    private final Map<String, String> byMuscle = new HashMap<>();

    private SwapCatalog() {
    }

    public static SwapCatalog load() {
        SwapCatalog catalog = new SwapCatalog();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                SwapCatalog.class.getResourceAsStream(RESOURCE), StandardCharsets.UTF_8))) {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (!line.isBlank() && !line.startsWith("#")) {
                    catalog.add(line.split("\t"));
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        catalog.ladders.forEach((ladder, names) -> names.forEach(name -> catalog.home.putIfAbsent(name, ladder)));
        return catalog;
    }

    private void add(String[] parts) {
        switch (parts[0]) {
            case "ladder" -> {
                if (!"-".equals(parts[2])) {
                    neighbors.put(parts[1], parts[2]);
                }
                ladders.put(parts[1], List.of(parts[3].split("; ")));
            }
            case "home" -> home.put(parts[1], parts[2]);
            case "support" -> support.put(parts[1], parts[2]);
            case "muscle" -> byMuscle.put(parts[1], parts[2]);
            default -> throw new IllegalStateException(RESOURCE + ": " + parts[0]);
        }
    }

    /** Todos los nombres del archivo: hay que tener sus datos para poder ofrecerlos. */
    public Set<String> exerciseNames() {
        Set<String> names = new LinkedHashSet<>(support.keySet());
        ladders.values().forEach(names::addAll);
        return names;
    }

    /** BAR, DIP_BARS o BENCH si el ejercicio necesita un apoyo que el catalogo no registra como equipo. */
    String supportOf(String name) {
        return support.get(name);
    }

    /**
     * Candidatos en orden: primero los que piden menos equipo dentro del mismo movimiento, despues los que
     * piden mas, y al final los movimientos vecinos.
     */
    List<List<String>> candidatesFor(TemplateExercise exercise) {
        List<List<String>> result = new ArrayList<>();
        String ladder = home.getOrDefault(exercise.name(), byMuscle.get(exercise.primaryMuscleGroup()));
        for (int step = 0; ladder != null && step < MAX_LADDERS; step++) {
            List<String> names = ladders.get(ladder);
            int index = names.indexOf(exercise.name());
            List<String> ordered = new ArrayList<>(names.subList(index + 1, names.size()));
            for (int before = index - 1; before >= 0; before--) {
                ordered.add(names.get(before));
            }
            result.add(ordered);
            ladder = neighbors.get(ladder);
        }
        return result;
    }
}

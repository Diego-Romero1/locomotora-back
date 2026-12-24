package com.locomotora.demo.progress.insights;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Lo que cuenta un entrenamiento ademas de las kcal (V1): series y volumen por musculo, en que se progreso, plan
 * cumplido y descanso real.
 *
 * <p>La app tiene las mismas reglas en {@code src/features/progress/trainingInsights.ts}; las dos pasan los casos de
 * {@code src/test/resources/insights/insights-fixtures.json}. Cambiar una sin la otra rompe esos tests.
 */
public final class TrainingInsights {
    /** Por encima, las formulas de fuerza estimada fallan demasiado para anunciar un record. */
    public static final int MAX_RECORD_REPS = 10;
    /** Una repeticion de diferencia en todo el ejercicio es ruido. */
    static final int MIN_REPS_CHANGE = 2;
    static final double RECORD_MARGIN_KG = 0.05;
    static final double SECONDS_PER_REP = 4;
    /** Con menos descansos medidos, la mediana no dice nada. */
    static final int MIN_RESTS = 3;

    static final double BUILDING_FROM = 5;
    static final double SOLID_FROM = 10;
    static final double SOLID_TO = 20;

    private TrainingInsights() {
    }

    /** {@code share}: 1 si el musculo es el principal del ejercicio, 0.5 si ayuda (vista exercise_volume_muscles). */
    public record MuscleShare(String muscle, double share) {
    }

    public record SetInput(Double weightKg, Integer reps, Instant completedAt) {
    }

    /**
     * Un ejercicio con sus series hechas. {@code lastSets}: las de la ultima vez (null o vacio si es la primera).
     * {@code previousBestE1rmKg}: mejor fuerza estimada anterior. {@code restSeconds}: descanso del plan.
     * {@code timed}: se aguanta (plancha), asi que {@code reps} son segundos.
     */
    public record ExerciseInput(
            List<MuscleShare> muscles,
            Integer restSeconds,
            Double previousBestE1rmKg,
            List<SetInput> sets,
            List<SetInput> lastSets,
            boolean timed
    ) {
    }

    /** {@code plannedSets}: series del plan, hechas o no (null en sesiones viejas). */
    public record SessionInput(Integer plannedSets, List<ExerciseInput> exercises) {
    }

    /** Series de un musculo. {@code indirect} ya viene multiplicado por 0.5. */
    public record MuscleSets(String muscle, double direct, double indirect, double total) {
    }

    /** Kilos movidos en ejercicios donde el musculo es el principal. */
    public record MuscleVolume(String muscle, double volumeKg) {
    }

    /** Volumen contra la ultima vez: solo ejercicios con kilos en ambas y la misma cantidad de series. */
    public record ComparableVolume(double currentKg, double previousKg, int changePct) {
    }

    public enum ProgressKind {
        /** Supera la mejor fuerza estimada, en una serie de 10 repeticiones o menos. */
        RECORD,
        /** Mas peso que la ultima vez con las mismas repeticiones o mas. */
        WEIGHT,
        /** Mismo peso y al menos 2 repeticiones mas en total. */
        REPS,
        SAME,
        LESS,
        FIRST_TIME;

        public boolean improved() {
            return this == RECORD || this == WEIGHT || this == REPS;
        }
    }

    /**
     * El mensaje de un ejercicio. {@code weightKg} y {@code reps}: la serie que lo justifica (la del record o la mejor
     * con el peso mas alto); {@code previous*}: la mejor de la ultima vez. {@code deltaReps} solo con el mismo peso.
     */
    public record Progress(
            ProgressKind kind,
            double weightKg,
            int reps,
            Double previousWeightKg,
            Integer previousReps,
            double deltaKg,
            int deltaReps
    ) {
    }

    public record PlanCompliance(int doneSets, Integer plannedSets, Integer percent) {
    }

    /**
     * {@code progress} va en el orden de los ejercicios; null si no hubo series con repeticiones. {@code compared}:
     * ejercicios que ya se habian hecho. Los descansos son medianas, null con menos de 3 medidos.
     */
    public record SessionInsights(
            List<MuscleSets> muscleSets,
            List<MuscleVolume> muscleVolume,
            double volumeKg,
            ComparableVolume comparableVolume,
            List<Progress> progress,
            int improved,
            int compared,
            PlanCompliance plan,
            Integer medianRestSeconds,
            Integer plannedRestSeconds
    ) {
    }

    /**
     * Un ejercicio dentro de un periodo. {@code sessions}: sus series hechas, una lista por sesion, de la mas vieja a
     * la mas nueva. {@code bestSetsBefore}: la mejor sesion anterior al periodo (null o vacio si no hay).
     */
    public record PeriodExercise(
            String exerciseId,
            String name,
            List<MuscleShare> muscles,
            Double previousBestE1rmKg,
            List<SetInput> bestSetsBefore,
            List<List<SetInput>> sessions
    ) {
    }

    /** {@code sessions}: en cuantas sesiones del periodo se hizo. */
    public record ExerciseChange(String exerciseId, String name, int sessions, Progress progress) {
    }

    /**
     * {@code days}: dias del periodo que ya pasaron, desde el primer entrenamiento de la persona. {@code muscleSets}
     * son totales; el promedio semanal sale de {@link #weeklyAverage}.
     */
    public record PeriodInsights(
            int days,
            List<MuscleSets> muscleSets,
            List<MuscleVolume> muscleVolume,
            List<ExerciseChange> progress,
            int improved,
            int compared
    ) {
    }

    /** Guia semanal de series por musculo. Es orientativa: los cortes no salen de un estudio. */
    public enum VolumeBand {
        LOW, BUILDING, SOLID, HIGH
    }

    public static VolumeBand weeklyBand(double weeklySets) {
        if (weeklySets < BUILDING_FROM) {
            return VolumeBand.LOW;
        }
        if (weeklySets < SOLID_FROM) {
            return VolumeBand.BUILDING;
        }
        return weeklySets <= SOLID_TO ? VolumeBand.SOLID : VolumeBand.HIGH;
    }

    /** Promedio semanal de un periodo; los de menos de 7 dias cuentan como una semana. */
    public static double weeklyAverage(double sets, int days) {
        return sets * 7 / Math.max(days, 7);
    }

    public static SessionInsights analyze(SessionInput session) {
        MuscleTally tally = new MuscleTally();
        double volume = 0;
        double current = 0;
        double previous = 0;
        int done = 0;
        List<Progress> progress = new ArrayList<>();
        List<Double> rests = new ArrayList<>();
        List<Double> plannedRests = new ArrayList<>();

        for (ExerciseInput exercise : session.exercises()) {
            int count = exercise.sets().size();
            double exerciseVolume = volume(exercise.sets(), count);
            done += count;
            volume += exerciseVolume;
            tally.add(exercise.muscles(), count, exerciseVolume);

            List<SetInput> last = exercise.lastSets() == null ? List.of() : exercise.lastSets();
            int same = Math.min(count, last.size());
            double comparable = volume(exercise.sets(), same);
            double comparableBefore = volume(last, same);
            if (comparable > 0 && comparableBefore > 0) {
                current += comparable;
                previous += comparableBefore;
            }
            progress.add(progressOf(exercise));
            addRests(exercise, rests, plannedRests);
        }

        List<Progress> known = progress.stream().filter(Objects::nonNull).toList();
        Integer planned = session.plannedSets();
        return new SessionInsights(
                tally.sets(),
                tally.volume(),
                round(volume),
                previous > 0
                        ? new ComparableVolume(round(current), round(previous),
                                (int) Math.round((current - previous) / previous * 100))
                        : null,
                Collections.unmodifiableList(progress),
                (int) known.stream().filter(item -> item.kind().improved()).count(),
                (int) known.stream().filter(item -> item.kind() != ProgressKind.FIRST_TIME).count(),
                new PlanCompliance(done, planned, planned == null || planned <= 0
                        ? null
                        : (int) Math.min(100, Math.round(done * 100.0 / planned))),
                median(rests),
                median(plannedRests));
    }

    /**
     * Un periodo: series y kilos por musculo, y cada ejercicio contra lo mejor que se tenia antes. {@code days}: dias
     * que cuentan para el promedio semanal.
     */
    public static PeriodInsights analyzePeriod(int days, List<PeriodExercise> exercises) {
        MuscleTally tally = new MuscleTally();
        List<ExerciseChange> changes = new ArrayList<>();
        for (PeriodExercise exercise : exercises) {
            for (List<SetInput> sets : exercise.sessions()) {
                tally.add(exercise.muscles(), sets.size(), volume(sets, sets.size()));
            }
            Progress progress = bestProgress(exercise);
            if (progress != null) {
                changes.add(new ExerciseChange(
                        exercise.exerciseId(), exercise.name(), exercise.sessions().size(), progress));
            }
        }
        // Lo que mas destaca primero; a igual mensaje, lo que mas se hizo.
        changes.sort(Comparator.comparing((ExerciseChange change) -> change.progress().kind())
                .thenComparing(Comparator.comparingInt(ExerciseChange::sessions).reversed())
                .thenComparing(ExerciseChange::name));
        return new PeriodInsights(
                days,
                tally.sets(),
                tally.volume(),
                changes,
                (int) changes.stream().filter(change -> change.progress().kind().improved()).count(),
                (int) changes.stream().filter(change -> change.progress().kind() != ProgressKind.FIRST_TIME).count());
    }

    /**
     * El mejor mensaje entre las sesiones del periodo, todas contra el mismo punto de partida: la mejor sesion anterior
     * o, si el ejercicio empezo en el periodo, su primera sesion. Con una sola sesion es la primera vez.
     */
    private static Progress bestProgress(PeriodExercise exercise) {
        List<List<SetInput>> sessions = exercise.sessions().stream().filter(sets -> !withReps(sets).isEmpty()).toList();
        if (sessions.isEmpty()) {
            return null;
        }
        List<SetInput> baseline = exercise.bestSetsBefore();
        Double bestBefore = exercise.previousBestE1rmKg();
        if (withReps(baseline).isEmpty() && sessions.size() > 1) {
            baseline = sessions.get(0);
            bestBefore = withReps(baseline).stream().filter(set -> weight(set) > 0)
                    .map(TrainingInsights::estimatedOneRepMax).max(Comparator.naturalOrder()).orElse(null);
            sessions = sessions.subList(1, sessions.size());
        }
        Progress best = null;
        for (List<SetInput> sets : sessions) {
            Progress progress = progressOf(new ExerciseInput(exercise.muscles(), null, bestBefore, sets, baseline, false));
            if (best == null || BY_MERIT.compare(progress, best) > 0) {
                best = progress;
            }
        }
        return best;
    }

    /** El mayor es el que mas mejora: primero por mensaje y, dentro de cada uno, por cuanto. */
    private static final Comparator<Progress> BY_MERIT = Comparator
            .comparing(Progress::kind, Comparator.reverseOrder())
            .thenComparingDouble(progress -> progress.kind() == ProgressKind.RECORD
                    ? estimatedOneRepMax(new SetInput(progress.weightKg(), progress.reps(), null))
                    : 0)
            .thenComparingDouble(Progress::deltaKg)
            .thenComparingInt(Progress::deltaReps)
            .thenComparingInt(Progress::reps);

    /** Series y kilos por musculo: las directas suman 1 y los kilos; las de apoyo, solo su parte de la serie. */
    private static final class MuscleTally {
        private final Map<String, double[]> sets = new LinkedHashMap<>();
        private final Map<String, Double> volumes = new LinkedHashMap<>();

        void add(List<MuscleShare> muscles, int count, double volumeKg) {
            for (MuscleShare share : muscles) {
                double[] totals = sets.computeIfAbsent(share.muscle(), key -> new double[2]);
                if (share.share() >= 1) {
                    totals[0] += count;
                    volumes.merge(share.muscle(), volumeKg, Double::sum);
                } else {
                    totals[1] += share.share() * count;
                }
            }
        }

        List<MuscleSets> sets() {
            return sets.entrySet().stream()
                    .map(entry -> new MuscleSets(entry.getKey(), entry.getValue()[0], entry.getValue()[1],
                            entry.getValue()[0] + entry.getValue()[1]))
                    .filter(item -> item.total() > 0)
                    .sorted(Comparator.comparingDouble(MuscleSets::total).reversed()
                            .thenComparing(Comparator.comparingDouble(MuscleSets::direct).reversed())
                            .thenComparing(MuscleSets::muscle))
                    .toList();
        }

        List<MuscleVolume> volume() {
            return volumes.entrySet().stream()
                    .filter(entry -> entry.getValue() > 0)
                    .map(entry -> new MuscleVolume(entry.getKey(), round(entry.getValue())))
                    .sorted(Comparator.comparingDouble(MuscleVolume::volumeKg).reversed()
                            .thenComparing(MuscleVolume::muscle))
                    .toList();
        }
    }

    /** Un solo mensaje por ejercicio, el primero que se cumple. Null sin series con repeticiones. */
    static Progress progressOf(ExerciseInput exercise) {
        List<SetInput> now = withReps(exercise.sets());
        if (now.isEmpty()) {
            return null;
        }
        List<SetInput> last = withReps(exercise.lastSets());
        double top = topWeight(now);
        List<Integer> reps = repsAt(now, top);
        int bestReps = Collections.max(reps);
        if (last.isEmpty()) {
            return new Progress(ProgressKind.FIRST_TIME, top, bestReps, null, null, 0, 0);
        }

        double lastTop = topWeight(last);
        List<Integer> lastReps = repsAt(last, lastTop);
        int lastBestReps = Collections.max(lastReps);
        double deltaKg = top - lastTop;
        int same = Math.min(reps.size(), lastReps.size());
        int deltaReps = deltaKg == 0 ? sum(reps, same) - sum(lastReps, same) : 0;

        SetInput record = recordSet(now, exercise.previousBestE1rmKg());
        if (record != null) {
            return new Progress(ProgressKind.RECORD, weight(record), record.reps(), lastTop, lastBestReps, deltaKg, deltaReps);
        }
        ProgressKind kind;
        if (deltaKg > 0) {
            kind = bestReps >= lastBestReps ? ProgressKind.WEIGHT : ProgressKind.SAME;
        } else if (deltaKg < 0) {
            kind = bestReps <= lastBestReps ? ProgressKind.LESS : ProgressKind.SAME;
        } else if (deltaReps >= MIN_REPS_CHANGE) {
            kind = ProgressKind.REPS;
        } else {
            kind = deltaReps <= -MIN_REPS_CHANGE ? ProgressKind.LESS : ProgressKind.SAME;
        }
        return new Progress(kind, top, bestReps, lastTop, lastBestReps, deltaKg, deltaReps);
    }

    private static SetInput recordSet(List<SetInput> sets, Double previousBest) {
        if (previousBest == null) {
            return null;
        }
        SetInput best = null;
        for (SetInput set : sets) {
            if (set.reps() <= MAX_RECORD_REPS && weight(set) > 0
                    && (best == null || estimatedOneRepMax(set) > estimatedOneRepMax(best))) {
                best = set;
            }
        }
        return best != null && estimatedOneRepMax(best) > previousBest + RECORD_MARGIN_KG ? best : null;
    }

    /** Fuerza estimada (Epley; con 1 rep, el peso). */
    private static double estimatedOneRepMax(SetInput set) {
        return set.reps() == 1 ? weight(set) : weight(set) * (1 + set.reps() / 30.0);
    }

    /** Descanso entre series seguidas del mismo ejercicio: tiempo entre las dos menos lo que duro la segunda. */
    private static void addRests(ExerciseInput exercise, List<Double> rests, List<Double> planned) {
        double secondsPerRep = exercise.timed() ? 1 : SECONDS_PER_REP;
        List<SetInput> done = exercise.sets().stream()
                .filter(set -> set.completedAt() != null)
                .sorted(Comparator.comparing(SetInput::completedAt))
                .toList();
        for (int i = 1; i < done.size(); i++) {
            double gap = Duration.between(done.get(i - 1).completedAt(), done.get(i).completedAt()).toMillis() / 1000.0;
            rests.add(Math.max(0, gap - reps(done.get(i)) * secondsPerRep));
            if (exercise.restSeconds() != null && exercise.restSeconds() > 0) {
                planned.add(exercise.restSeconds().doubleValue());
            }
        }
    }

    private static Integer median(List<Double> values) {
        if (values.size() < MIN_RESTS) {
            return null;
        }
        List<Double> sorted = values.stream().sorted().toList();
        int middle = sorted.size() / 2;
        double value = sorted.size() % 2 == 1 ? sorted.get(middle) : (sorted.get(middle - 1) + sorted.get(middle)) / 2;
        return (int) Math.round(value);
    }

    private static List<SetInput> withReps(List<SetInput> sets) {
        return sets == null ? List.of() : sets.stream().filter(set -> reps(set) > 0).toList();
    }

    private static double topWeight(List<SetInput> sets) {
        return sets.stream().mapToDouble(TrainingInsights::weight).max().orElse(0);
    }

    private static List<Integer> repsAt(List<SetInput> sets, double weightKg) {
        return sets.stream().filter(set -> weight(set) == weightKg).map(SetInput::reps).toList();
    }

    private static int sum(List<Integer> values, int count) {
        return values.stream().limit(count).mapToInt(Integer::intValue).sum();
    }

    private static double volume(List<SetInput> sets, int count) {
        return sets.stream().limit(count).mapToDouble(set -> weight(set) * reps(set)).sum();
    }

    private static double weight(SetInput set) {
        return set.weightKg() == null || set.weightKg() < 0 ? 0 : set.weightKg();
    }

    private static int reps(SetInput set) {
        return set.reps() == null || set.reps() < 0 ? 0 : set.reps();
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }
}

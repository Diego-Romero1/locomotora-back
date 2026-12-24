package com.locomotora.demo.routine.dto;

import com.locomotora.demo.progress.insights.TrainingInsights.PeriodInsights;
import com.locomotora.demo.progress.insights.TrainingInsights.SessionInsights;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Contratos del historial (Fase 3): lista, detalle, correccion de sesiones y progreso por ejercicio. */
public final class HistoryDtos {
    private HistoryDtos() {
    }

    /** Una fila del historial. */
    public record SessionListItem(
            String id,
            String kind,
            String routineId,
            String routineTitle,
            String dayTitle,
            String startedAt,
            String completedAt,
            long durationSeconds,
            int completedSets,
            int exerciseCount,
            BigDecimal totalVolumeKg,
            Integer perceivedExertion,
            int recordCount,
            /** Series que tenia el plan (null en sesiones anteriores a K2). */
            Integer plannedSets,
            /** Kcal estimadas (null si todavia no se calcularon). */
            BigDecimal energyKcal
    ) {
    }

    public record SessionPage(List<SessionListItem> items, String nextCursor) {
    }

    public record SessionDetail(
            SessionListItem session,
            String notes,
            List<SessionExercise> exercises,
            SessionEnergy energy,
            /** Musculos, progresos, volumen, plan y descanso. {@code progress} va en el orden de {@code exercises}. */
            SessionInsights insights
    ) {
    }

    /**
     * Como se calcularon las kcal de la sesion. {@code workKcal}: lo gastado en las series (el resto, en descansos).
     * Null si todavia no se calcularon.
     */
    public record SessionEnergy(
            BigDecimal kcal,
            BigDecimal workKcal,
            BigDecimal bodyWeightKg,
            boolean bodyWeightEstimated,
            boolean personalized,
            int modelVersion
    ) {
    }

    public record SessionExercise(
            int position,
            String exerciseId,
            String name,
            String primaryMuscleGroup,
            String routineExerciseId,
            Plan plan,
            String notes,
            List<SessionSet> sets,
            BigDecimal energyKcal
    ) {
    }

    /** El plan del momento, copiado al guardar (null en sesiones anteriores a la Fase 1). */
    public record Plan(Integer repsMin, Integer repsMax, BigDecimal weightKg, Integer restSeconds) {
    }

    public record SessionSet(
            String id,
            int setNumber,
            Integer reps,
            BigDecimal weightKg,
            boolean completed,
            boolean record,
            BigDecimal energyKcal
    ) {
    }

    /** Correccion de una sesion: valores de series existentes, series a borrar, esfuerzo y notas. */
    public record SessionUpdateRequest(
            @Min(1) @Max(10) Integer perceivedExertion,
            @Size(max = 2000) String notes,
            @Size(max = 500) List<@Valid @NotNull SetUpdate> sets,
            @Size(max = 500) List<@NotNull UUID> deletedSetIds
    ) {
    }

    public record SetUpdate(
            @NotNull UUID id,
            @Min(0) @Max(1000) Integer reps,
            @DecimalMin("0.0") @DecimalMax("2000.0") BigDecimal weightKg
    ) {
    }

    /** Ejercicio entrenado alguna vez, para la lista de Progreso › Ejercicios. */
    public record TrainedExercise(
            String exerciseId,
            String name,
            String primaryMuscleGroup,
            int sessionCount,
            String lastCompletedAt,
            BigDecimal bestEstimatedOneRepMaxKg
    ) {
    }

    public record ExerciseHistory(
            String exerciseId,
            String name,
            String primaryMuscleGroup,
            List<ExercisePoint> points,
            ExerciseRecords records
    ) {
    }

    /** Una sesion en la historia del ejercicio: su mejor serie y el volumen del ejercicio. */
    public record ExercisePoint(
            String sessionId,
            String completedAt,
            BigDecimal bestWeightKg,
            Integer bestReps,
            BigDecimal estimatedOneRepMaxKg,
            BigDecimal volumeKg,
            int setCount,
            BigDecimal energyKcal
    ) {
    }

    public record ExerciseRecords(RecordValue bestEstimatedOneRepMax, RecordValue heaviest, RecordValue mostVolume) {
    }

    /** {@code value} es la fuerza estimada, el peso o el volumen segun el record. */
    public record RecordValue(BigDecimal value, BigDecimal weightKg, Integer reps, String completedAt, String sessionId) {
    }

    /** Una semana (lunes a domingo, en la zona horaria pedida). */
    public record WeekStats(
            String weekStart,
            int sessions,
            int trainedDays,
            int completedSets,
            BigDecimal volumeKg,
            BigDecimal energyKcal,
            /** Tiempo entrenando (sin pausas) de las sesiones de la semana. */
            long activeSeconds
    ) {
    }

    /** Totales de un periodo. {@code partialSessions}: sesiones que no completaron las series del plan. */
    public record PeriodTotals(
            int sessions,
            int trainedDays,
            int completedSets,
            BigDecimal volumeKg,
            BigDecimal energyKcal,
            long activeSeconds,
            int partialSessions
    ) {
    }

    /** Un tramo del grafico del periodo: dia, semana (lunes) o mes (dia 1) segun el largo del periodo. */
    public record PeriodBucket(
            String start,
            int sessions,
            int completedSets,
            BigDecimal volumeKg,
            BigDecimal energyKcal,
            long activeSeconds
    ) {
    }

    /**
     * Progreso de un periodo elegido (fechas incluidas, en la zona del telefono) y del periodo con el que se compara.
     * {@code sessions}: las mas recientes del periodo, hasta {@code sessionCount}.
     */
    public record PeriodSummary(
            String from,
            String to,
            String granularity,
            PeriodTotals totals,
            String previousFrom,
            String previousTo,
            PeriodTotals previous,
            List<PeriodBucket> buckets,
            List<MuscleEffort> muscles,
            List<SessionListItem> sessions,
            int sessionCount,
            /** Series por musculo y en que se progreso contra lo mejor de antes. */
            PeriodInsights insights
    ) {
    }

    /** Un dia de rutina (o entrenamiento libre) hecho en el periodo, y cuantas veces. {@code key} sirve para elegirlo. */
    public record PeriodWorkout(String key, String routineTitle, String dayTitle, int sessions) {
    }

    /** Lo que necesita la imagen para compartir un periodo: que se entreno, y los numeros de lo elegido. */
    public record PeriodShare(List<PeriodWorkout> workouts, PeriodTotals totals, PeriodInsights insights) {
    }

    /** Esfuerzo por grupo muscular principal en un periodo: kcal y series hechas. */
    public record MuscleEffort(String muscleGroup, BigDecimal energyKcal, int completedSets) {
    }
}

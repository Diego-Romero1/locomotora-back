package com.locomotora.demo.routine.template;

import com.locomotora.demo.common.ApiException;
import com.locomotora.demo.routine.dto.ExerciseResponse;
import com.locomotora.demo.routine.dto.RoutineDayResponse;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.dto.TemplateInfo;
import com.locomotora.demo.routine.service.Objectives;
import com.locomotora.demo.routine.template.RoutineTemplate.Item;
import com.locomotora.demo.routine.template.RoutineTemplateRepository.StoredProfile;
import com.locomotora.demo.routine.service.RoutineReadService;
import java.time.LocalDate;
import java.time.Period;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Plantillas globales: lista, vista previa adaptada al perfil, recomendacion y copia a la cuenta del usuario. */
@Service
public class RoutineTemplateService {
    private static final Set<String> LEVELS = Set.of("BEGINNER", "INTERMEDIATE", "ADVANCED");
    private static final int DEFAULT_DAYS = 3;
    private static final int ADULT_AGE = 18;

    private final RoutineTemplateRepository repository;
    private final RoutineReadService routineReadService;
    private final SwapCatalog swaps = SwapCatalog.load();
    private final TemplateAdapter adapter = new TemplateAdapter(swaps);
    private final TemplateRecommender recommender = new TemplateRecommender(swaps);

    public RoutineTemplateService(RoutineTemplateRepository repository, RoutineReadService routineReadService) {
        this.repository = repository;
        this.routineReadService = routineReadService;
    }

    /** Lista liviana: sin dias ni ejercicios, que se piden al abrir una. */
    @Transactional(readOnly = true)
    public List<RoutineResponse> list(String goal, UUID userId) {
        String objective = Objectives.canonicalOrRaw(goal);
        TemplateProfile profile = profileOf(userId);
        return repository.findAll().stream()
                .filter(template -> objective == null || objective.equals(template.objective()))
                .map(template -> summary(template, profile))
                .toList();
    }

    @Transactional(readOnly = true)
    public RoutineResponse preview(UUID templateId, boolean original, UUID userId) {
        return detail(require(templateId), original, profileOf(userId));
    }

    @Transactional(readOnly = true)
    public RoutineResponse recommendation(UUID userId) {
        TemplateProfile profile = profileOf(userId);
        return detail(best(profile), false, profile);
    }

    /** Las mas indicadas, livianas como en la lista. */
    @Transactional(readOnly = true)
    public List<RoutineResponse> recommendations(int limit, UUID userId) {
        TemplateProfile profile = profileOf(userId);
        return recommender.suggest(repository.findAll(), profile, Math.max(1, Math.min(limit, 10))).stream()
                .map(template -> summary(template, profile))
                .toList();
    }

    @Transactional
    public RoutineResponse use(UUID templateId, boolean original, UUID userId) {
        return copy(require(templateId), original, profileOf(userId), userId);
    }

    @Transactional
    public RoutineResponse useRecommendation(UUID userId) {
        TemplateProfile profile = profileOf(userId);
        return copy(best(profile), false, profile, userId);
    }

    private RoutineResponse copy(RoutineTemplate template, boolean original, TemplateProfile profile, UUID userId) {
        RoutineTemplate chosen = original ? template : adapt(template, profile).template();
        return routineReadService.getRoutine(repository.insertCopy(chosen, userId), userId);
    }

    private RoutineTemplate best(TemplateProfile profile) {
        return recommender.rank(repository.findAll(), profile).stream().findFirst()
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "No routine templates available"));
    }

    private RoutineTemplate require(UUID id) {
        RoutineTemplate template = repository.find(id);
        if (template == null) {
            throw new ApiException(HttpStatus.NOT_FOUND, "Routine template not found");
        }
        return template;
    }

    private TemplateAdapter.Result adapt(RoutineTemplate template, TemplateProfile profile) {
        return adapter.adapt(template, profile, repository.findExercisesByName(swaps.exerciseNames()));
    }

    private RoutineResponse summary(RoutineTemplate template, TemplateProfile profile) {
        return response(template, List.of(),
                new TemplateInfo(template.place(), template.focus(), matches(template, profile), true, List.of(),
                        List.of()));
    }

    private RoutineResponse detail(RoutineTemplate template, boolean original, TemplateProfile profile) {
        TemplateAdapter.Result result = original
                ? new TemplateAdapter.Result(template, List.of())
                : adapt(template, profile);
        Map<String, String> instructions = repository.findInstructions(result.template().days().stream()
                .flatMap(day -> day.items().stream()).map(item -> item.exercise().id()).distinct().toList());
        List<RoutineDayResponse> days = result.template().days().stream()
                .map(day -> new RoutineDayResponse(day.id().toString(), day.index(), day.title(), day.focus(),
                        day.items().stream().map(item -> exercise(item, instructions)).toList()))
                .toList();
        return response(result.template(), days, new TemplateInfo(template.place(), template.focus(),
                matches(template, profile), original, result.changes(), needs(result.template(), profile)));
    }

    /** En casa, los apoyos que la rutina da por hechos y conviene avisar (barra para colgarse, paralelas, banco). */
    private List<String> needs(RoutineTemplate template, TemplateProfile profile) {
        if (profile.trainsAtGym()) {
            return List.of();
        }
        return template.days().stream()
                .flatMap(day -> day.items().stream())
                .map(item -> swaps.supportOf(item.exercise().name()))
                .filter(Objects::nonNull)
                .distinct()
                .sorted()
                .toList();
    }

    private static RoutineResponse response(RoutineTemplate template, List<RoutineDayResponse> days, TemplateInfo info) {
        return new RoutineResponse(
                template.id().toString(),
                template.title(),
                template.description(),
                template.objective(),
                template.difficulty(),
                template.roundedMinutes(),
                template.days().size(),
                template.categoryId() == null ? null : template.categoryId().toString(),
                template.categoryName(),
                template.split(),
                "TEMPLATE",
                template.key() != null,
                template.key(),
                days,
                days.isEmpty() ? List.of() : days.get(0).exercises()
        ).withTemplate(info);
    }

    private static ExerciseResponse exercise(Item item, Map<String, String> instructions) {
        TemplateExercise exercise = item.exercise();
        Integer top = item.repsMax() != null ? item.repsMax() : item.repsMin();
        int reps = item.targetReps() != null ? item.targetReps() : top != null ? top : 0;
        return new ExerciseResponse(item.id().toString(), exercise.id(), exercise.name(), item.sets(), reps,
                item.repsMin(), item.repsMax(), item.restSeconds(), exercise.primaryMuscleGroup(), item.notes(),
                exercise.equipment(), instructions.get(exercise.id()), exercise.measure());
    }

    private static List<String> matches(RoutineTemplate template, TemplateProfile profile) {
        List<String> matches = new ArrayList<>();
        if (profile.goal().equals(template.objective())) {
            matches.add("GOAL");
        }
        if (profile.daysPerWeek() == template.days().size()) {
            matches.add("DAYS");
        }
        if (profile.level().equals(template.difficulty())) {
            matches.add("LEVEL");
        }
        return matches;
    }

    TemplateProfile profileOf(UUID userId) {
        return normalize(repository.findProfile(userId), LocalDate.now());
    }

    /** Datos faltantes: ganar musculo, principiante y 3 dias. Sin equipo ni minutos cargados no se ajusta por eso. */
    static TemplateProfile normalize(StoredProfile stored, LocalDate today) {
        if (stored == null) {
            return new TemplateProfile(Objectives.BUILD_MUSCLE, "BEGINNER", DEFAULT_DAYS, null, null, false, List.of(),
                    null, Set.of(), false);
        }
        String goal = Objectives.canonicalOrRaw(stored.goal());
        String level = upper(stored.level());
        boolean cautious = (stored.birthDate() != null
                && Period.between(stored.birthDate(), today).getYears() < ADULT_AGE)
                || (stored.healthFlags() != null && !stored.healthFlags().isEmpty());
        String style = upper(stored.style());
        return new TemplateProfile(
                goal != null && Objectives.CANONICAL.contains(goal) ? goal : Objectives.BUILD_MUSCLE,
                cautiousLevel(level != null && LEVELS.contains(level) ? level : "BEGINNER", cautious),
                positive(stored.daysPerWeek()) == null ? DEFAULT_DAYS : stored.daysPerWeek(),
                positive(stored.sessionMinutes()),
                style,
                "GLUTES".equals(stored.focus()),
                codes(stored.equipment()),
                stored.location(),
                Set.copyOf(codes(stored.injuredZones())),
                cautious);
    }

    /** Con una condicion de salud o siendo menor, el plan arranca un nivel por debajo. */
    static String cautiousLevel(String level, boolean cautious) {
        if (!cautious) {
            return level;
        }
        return "ADVANCED".equals(level) ? "INTERMEDIATE" : "BEGINNER";
    }

    private static Integer positive(Integer value) {
        return value == null || value < 1 ? null : value;
    }

    private static String upper(String value) {
        return value == null || value.isBlank() ? null : value.trim().toUpperCase(Locale.ROOT);
    }

    private static List<String> codes(String csv) {
        return csv == null ? List.of() : Arrays.stream(csv.split(","))
                .map(RoutineTemplateService::upper)
                .filter(code -> code != null)
                .distinct()
                .toList();
    }
}

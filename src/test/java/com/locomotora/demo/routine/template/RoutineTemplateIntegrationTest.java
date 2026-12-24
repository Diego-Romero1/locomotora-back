package com.locomotora.demo.routine.template;

import static org.assertj.core.api.Assertions.assertThat;

import com.locomotora.demo.ai.tools.ExerciseCatalogFilter;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.repository.RoutineRepository;
import com.locomotora.demo.routine.service.RoutineReadService;
import com.locomotora.demo.routine.template.RoutineTemplate.Day;
import com.locomotora.demo.routine.template.RoutineTemplate.Item;
import com.locomotora.demo.routine.template.TemplateChange.Kind;
import com.locomotora.demo.routine.template.TemplateChange.Reason;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** V31, recomendador y adaptacion sobre un Postgres real, con las plantillas y el catalogo de verdad. */
@Testcontainers
class RoutineTemplateIntegrationTest {
    @Container
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17-alpine");

    private static final Map<String, List<String>> EQUIPMENT = Map.of(
            "FULL_GYM", List.of("BODYWEIGHT", "DUMBBELLS", "BARBELL", "KETTLEBELLS", "RESISTANCE_BANDS", "MACHINES"),
            "BASIC_GYM", List.of("BODYWEIGHT", "DUMBBELLS", "BARBELL"),
            "HOME_EQUIPPED", List.of("BODYWEIGHT", "DUMBBELLS", "RESISTANCE_BANDS"),
            "HOME_NONE", List.of("BODYWEIGHT"),
            "HOME_KETTLEBELL", List.of("BODYWEIGHT", "KETTLEBELLS"));
    private static final List<String> GOALS =
            List.of("BUILD_MUSCLE", "IMPROVE_STRENGTH", "LOSE_WEIGHT", "GENERAL_FITNESS", "IMPROVE_ENDURANCE");
    private static final List<String> LEVELS = List.of("BEGINNER", "INTERMEDIATE", "ADVANCED");

    private static JdbcTemplate jdbc;
    private static RoutineTemplateService service;
    private static List<RoutineTemplate> templates;
    private static Map<String, TemplateExercise> catalog;
    private static final SwapCatalog SWAPS = SwapCatalog.load();
    private static final TemplateRules RULES = new TemplateRules(SWAPS);
    private static final TemplateAdapter ADAPTER = new TemplateAdapter(SWAPS);
    private static final TemplateRecommender RECOMMENDER = new TemplateRecommender(SWAPS);

    @BeforeAll
    static void migrate() {
        Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword())
                .locations("classpath:db/migration")
                .load()
                .migrate();
        jdbc = new JdbcTemplate(
                new DriverManagerDataSource(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));
        RoutineTemplateRepository repository = new RoutineTemplateRepository(jdbc);
        service = new RoutineTemplateService(repository, new RoutineReadService(new RoutineRepository(jdbc)));
        templates = repository.findAll();
        catalog = repository.findExercisesByName(SWAPS.exerciseNames());
    }

    @Test
    void theCatalogHas36CompleteTemplates() {
        assertThat(templates).hasSize(36);
        assertThat(templates).allSatisfy(template -> {
            assertThat(template.place()).as(template.key()).isIn(EQUIPMENT.keySet());
            assertThat(template.days()).as(template.key()).hasSizeBetween(2, 6)
                    .allSatisfy(day -> assertThat(day.items()).hasSizeBetween(3, 7));
        });
        assertThat(templates.stream().map(RoutineTemplate::title)).doesNotHaveDuplicates();
        assertThat(templates.stream().filter(template -> template.focus() != null)).hasSize(3);
    }

    @Test
    void newTemplatesRespectTheirLevelAndPlace() {
        // Las 7 de V6 son anteriores a estas reglas: se ajustan al abrirlas.
        List<RoutineTemplate> added = templates.stream().filter(template -> !template.key().endsWith("_DAYS")).toList();
        assertThat(added).hasSize(29);
        for (RoutineTemplate template : added) {
            Set<String> allowed = ExerciseCatalogFilter.allowedEquipment(EQUIPMENT.get(template.place()));
            for (Item item : template.days().stream().flatMap(day -> day.items().stream()).toList()) {
                TemplateExercise exercise = item.exercise();
                String where = template.key() + ": " + exercise.name();
                assertThat(allowed).as(where).contains(exercise.equipment());
                if (!(template.key().equals("STR3_5X5") && exercise.name().equals("Peso muerto"))) {
                    assertThat(TemplateProfile.rank(exercise.difficulty())).as(where)
                            .isLessThanOrEqualTo(TemplateProfile.rank(template.difficulty()));
                }
            }
        }
    }

    @Test
    void everySwapNameIsInTheCatalog() {
        assertThat(SWAPS.exerciseNames()).allSatisfy(name -> assertThat(catalog).containsKey(name));
        assertThat(jdbc.queryForList(
                "SELECT name FROM exercises WHERE measure = 'SECONDS' ORDER BY name", String.class))
                .containsExactly("Cuerpo hueco (hollow hold)", "Plancha", "Plancha lateral");
    }

    /** Todos los perfiles posibles: nadie recibe algo que no puede hacer. */
    @Test
    void everyProfileGetsARoutineItCanDo() {
        int profiles = 0;
        int sameGoal = 0;
        for (String goal : GOALS) {
            for (String place : List.of("FULL_GYM", "BASIC_GYM", "HOME_EQUIPPED", "HOME_NONE")) {
                for (String level : LEVELS) {
                    for (int days = 1; days <= 7; days++) {
                        for (int minutes : new int[] {30, 45, 60, 75, 90, 120}) {
                            for (String zone : List.of("", "KNEE", "SHOULDER", "LOWER_BACK", "WRIST", "ELBOW", "HIP", "ANKLE", "NECK")) {
                                TemplateProfile profile = new TemplateProfile(goal, level, days, minutes, null, false,
                                        EQUIPMENT.get(place), place, zone.isEmpty() ? Set.of() : Set.of(zone), false);
                                RoutineTemplate best = RECOMMENDER.rank(templates, profile).get(0);
                                profiles++;
                                sameGoal += goal.equals(best.objective()) ? 1 : 0;
                                checkDoable(ADAPTER.adapt(best, profile, catalog).template(), profile);
                            }
                        }
                    }
                }
            }
        }
        assertThat(sameGoal / (double) profiles).isGreaterThan(0.9);
    }

    /** Tambien al abrir a mano cualquier plantilla, aunque no sea la recomendada. */
    @Test
    void anyTemplateCanBeOpenedByAnyone() {
        for (RoutineTemplate template : templates) {
            for (String place : EQUIPMENT.keySet()) {
                for (String level : LEVELS) {
                    for (String zone : List.of("", "KNEE", "SHOULDER", "LOWER_BACK", "WRIST")) {
                        String location = place.equals("HOME_KETTLEBELL") ? "HOME_EQUIPPED" : place;
                        TemplateProfile profile = new TemplateProfile("BUILD_MUSCLE", level, 3, 45, null, false,
                                EQUIPMENT.get(place), location, zone.isEmpty() ? Set.of() : Set.of(zone), true);
                        checkDoable(ADAPTER.adapt(template, profile, catalog).template(), profile);
                    }
                }
            }
        }
    }

    private static void checkDoable(RoutineTemplate template, TemplateProfile profile) {
        String who = template.key() + " / " + profile;
        for (Day day : template.days()) {
            assertThat(day.items()).as(who).isNotEmpty();
            assertThat(day.items().stream().map(item -> item.exercise().name())).as(who).doesNotHaveDuplicates();
            assertThat((double) day.minutes()).as(who).isLessThanOrEqualTo(profile.sessionMinutes() * 1.1);
            for (Item item : day.items()) {
                assertThat(RULES.blocker(item.exercise(), profile)).as(who + ": " + item.exercise().name()).isNull();
                if ("HOME_NONE".equals(profile.place()) && !profile.trainsAtGym()) {
                    assertThat(SWAPS.supportOf(item.exercise().name())).as(who + ": " + item.exercise().name()).isNull();
                }
            }
        }
    }

    @Test
    void theGoalOfTheProfileCounts() {
        assertThat(bestFor("LOSE_WEIGHT", "BEGINNER", "HOME_NONE", false)).isEqualTo("FAT3_BW");
        assertThat(bestFor("IMPROVE_STRENGTH", "INTERMEDIATE", "BASIC_GYM", false)).isEqualTo("STR3_5X5");
        assertThat(bestFor("GENERAL_FITNESS", "BEGINNER", "HOME_EQUIPPED", false)).isEqualTo("GEN3_DB");
        assertThat(bestFor("BUILD_MUSCLE", "BEGINNER", "FULL_GYM", false)).isEqualTo("FULL_BODY_BEGINNER_3_DAYS");
        assertThat(bestFor("BUILD_MUSCLE", "BEGINNER", "FULL_GYM", true)).isEqualTo("GLUTE3_GYM");
    }

    private static String bestFor(String goal, String level, String place, boolean glutes) {
        return RECOMMENDER.rank(templates, new TemplateProfile(goal, level, 3, 45, null, glutes, EQUIPMENT.get(place),
                place, Set.of(), false)).get(0).key();
    }

    @Test
    void previewExplainsTheChangesAndTheCopyMatchesIt() {
        UUID user = user("plantillas@test.local");
        jdbc.update("INSERT INTO user_profiles (user_id, experience_level, training_days_per_week, "
                + "session_duration_minutes, training_location) VALUES (?, 'BEGINNER', 3, 45, 'HOME_EQUIPPED')", user);
        jdbc.update("INSERT INTO user_goals (user_id, goal_type) VALUES (?, 'LOSE_WEIGHT')", user);
        for (String equipment : EQUIPMENT.get("HOME_EQUIPPED")) {
            jdbc.update("INSERT INTO user_equipment (user_id, equipment_name) VALUES (?, ?)", user, equipment);
        }
        jdbc.update("INSERT INTO user_limitations (user_id, limitation_type) VALUES (?, 'KNEE')", user);

        RoutineResponse preview = service.recommendation(user);
        assertThat(preview.templateKey()).isEqualTo("FAT3_DB");
        assertThat(preview.template().matches()).containsExactly("GOAL", "DAYS", "LEVEL");
        assertThat(preview.template().changes()).isNotEmpty().allSatisfy(change -> {
            assertThat(change.kind()).isEqualTo(Kind.SWAPPED);
            assertThat(change.reason()).isEqualTo(Reason.INJURY);
        });
        assertThat(names(preview)).doesNotContain("Sentadilla goblet", "Zancadas con mancuernas");

        RoutineResponse copy = service.useRecommendation(user);
        assertThat(names(copy)).isEqualTo(names(preview));
        assertThat(copy.isTemplate()).isFalse();
        assertThat(copy.template()).isNull();
        assertThat(copy.source()).isEqualTo("TEMPLATE");
        assertThat(copy.daysPerWeek()).isEqualTo(3);
        assertThat(copy.days().stream().flatMap(day -> day.exercises().stream())
                .filter(exercise -> exercise.name().equals("Plancha"))).isNotEmpty()
                .allSatisfy(exercise -> assertThat(exercise.measure()).isEqualTo("SECONDS"));

        UUID id = UUID.fromString(preview.id());
        assertThat(names(service.preview(id, true, user))).contains("Sentadilla goblet");
        assertThat(names(service.use(id, true, user))).contains("Sentadilla goblet");

        // En casa se avisa que hace falta una barra o paralelas; con esta plantilla no hace falta nada.
        assertThat(preview.template().needs()).isEmpty();
        UUID calisthenics = UUID.fromString(service.list("IMPROVE_STRENGTH", user).stream()
                .filter(template -> "HOME_NONE".equals(template.template().place())).findFirst().orElseThrow().id());
        assertThat(service.preview(calisthenics, true, user).template().needs()).containsExactly("BAR", "DIP_BARS");

        // Las alternativas tambien son para casa, no una de gimnasio adaptada.
        assertThat(service.recommendations(3, user))
                .allSatisfy(option -> assertThat(option.template().place()).startsWith("HOME_"));
        assertThat(service.recommendations(3, user)).hasSize(3).first()
                .satisfies(first -> assertThat(first.templateKey()).isEqualTo("FAT3_DB"));
    }

    /** Sin equipo no se dan por hechas la barra ni las paralelas; la original sigue disponible, con su aviso. */
    @Test
    void withoutEquipmentPullUpsAndDipsAreSwapped() {
        UUID user = user("sinequipo@test.local");
        jdbc.update("INSERT INTO user_profiles (user_id, experience_level, training_days_per_week, "
                + "session_duration_minutes, training_location) VALUES (?, 'INTERMEDIATE', 3, 45, 'HOME_NONE')", user);
        jdbc.update("INSERT INTO user_goals (user_id, goal_type) VALUES (?, 'IMPROVE_STRENGTH')", user);
        jdbc.update("INSERT INTO user_equipment (user_id, equipment_name) VALUES (?, 'BODYWEIGHT')", user);

        RoutineResponse plan = service.recommendation(user);
        assertThat(plan.templateKey()).isEqualTo("CALI3");
        assertThat(plan.description()).doesNotContainIgnoringCase("barra").doesNotContainIgnoringCase("dominadas");
        assertThat(plan.template().needs()).isEmpty();
        assertThat(plan.template().changes()).hasSize(7).allSatisfy(change -> {
            assertThat(change.kind()).isEqualTo(Kind.SWAPPED);
            assertThat(change.reason()).isEqualTo(Reason.EQUIPMENT);
        });
        assertThat(names(plan)).doesNotContain("Dominadas neutras", "Fondos en paralelas", "Elevaciones de piernas",
                "Remo invertido").contains("Remo con mochila");

        RoutineResponse original = service.preview(UUID.fromString(plan.id()), true, user);
        assertThat(original.template().needs()).containsExactly("BAR", "DIP_BARS");
    }

    @Test
    void theListIsLightAndWorksWithoutAProfile() {
        UUID user = user("sinperfil@test.local");
        List<RoutineResponse> list = service.list(null, user);
        assertThat(list).hasSize(36).allSatisfy(template -> {
            assertThat(template.days()).isEmpty();
            assertThat(template.daysPerWeek()).isPositive();
            assertThat(template.estimatedDurationMinutes()).isBetween(20, 90);
            assertThat(template.template().place()).isNotNull();
        });
        assertThat(service.list("STRENGTH", user)).hasSize(6);
        // Sin perfil no hay nada que ajustar.
        RoutineResponse recommended = service.recommendation(user);
        assertThat(recommended.objective()).isEqualTo("BUILD_MUSCLE");
        assertThat(recommended.template().changes()).isEmpty();
    }

    private static UUID user(String email) {
        return jdbc.queryForObject("INSERT INTO users (email, password_hash, name) VALUES (?, 'x', 'Prueba') RETURNING id",
                UUID.class, email);
    }

    private static List<String> names(RoutineResponse routine) {
        return routine.days().stream().flatMap(day -> day.exercises().stream()).map(exercise -> exercise.name()).toList();
    }
}

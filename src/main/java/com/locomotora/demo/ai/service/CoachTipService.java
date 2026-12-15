package com.locomotora.demo.ai.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.locomotora.demo.ai.client.AiModelClient;
import com.locomotora.demo.ai.client.AiModelClient.Completion;
import com.locomotora.demo.ai.client.AiModelClient.StopReason;
import com.locomotora.demo.ai.client.AiModelClient.Turn;
import com.locomotora.demo.ai.client.AiUnavailableException;
import com.locomotora.demo.ai.config.AiModelCatalog.Feature;
import com.locomotora.demo.ai.config.AiProperties;
import com.locomotora.demo.ai.dto.CoachTipResponse;
import com.locomotora.demo.ai.repository.AiContextRepository;
import com.locomotora.demo.ai.repository.AiRepository;
import com.locomotora.demo.ai.repository.CoachTipRepository;
import com.locomotora.demo.common.CurrentUser;
import com.locomotora.demo.routine.dto.RoutineDayResponse;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.dto.TodayResponse;
import com.locomotora.demo.routine.service.TrainingService;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * D3: consejo del coach para el dia de descanso (como descansar y que comer), escrito por la IA segun el perfil
 * del usuario. Se genera una vez por dia y se guarda en el servidor. Si la IA no esta disponible o no hay cupo
 * no hay consejo: nunca se reemplaza por un texto fijo.
 */
@Service
public class CoachTipService {
    public static final String KIND_REST = "REST";
    public static final String KIND_PRE_WORKOUT = "PRE_WORKOUT";
    /** Largo maximo del consejo de antes de entrenar: va en el cuerpo de la notificacion. */
    static final int PRE_WORKOUT_MAX = 200;
    static final String FEATURE = "DAILY_TIP";
    /** Tras un intento fallido, no se vuelve a llamar a la IA antes de este tiempo. */
    static final Duration RETRY_AFTER = Duration.ofMinutes(30);
    static final long MAX_TOKENS = 450;
    static final Set<String> TOPICS = Set.of("REST", "SLEEP", "FOOD", "HYDRATION", "MOBILITY");
    private static final Locale SPANISH = Locale.forLanguageTag("es");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Logger log = LoggerFactory.getLogger(CoachTipService.class);

    private final AiModelClient client;
    private final AiSettingsService settings;
    private final AiProperties properties;
    private final AiRepository aiRepository;
    private final AiContextRepository contextRepository;
    private final CoachTipRepository tipRepository;
    private final TrainingService trainingService;

    public CoachTipService(
            AiModelClient client,
            AiSettingsService settings,
            AiProperties properties,
            AiRepository aiRepository,
            AiContextRepository contextRepository,
            CoachTipRepository tipRepository,
            TrainingService trainingService
    ) {
        this.client = client;
        this.settings = settings;
        this.properties = properties;
        this.aiRepository = aiRepository;
        this.contextRepository = contextRepository;
        this.tipRepository = tipRepository;
        this.trainingService = trainingService;
    }

    /** El consejo de descanso de hoy; lo genera la primera vez que se pide en un dia de descanso. */
    public CoachTipResponse restTip(String timeZone, Instant now) {
        UUID userId = CurrentUser.id();
        ZoneId zone = TrainingService.parseZone(timeZone);
        LocalDate date = now.atZone(zone).toLocalDate();
        String day = date.toString();

        Optional<CoachTipResponse> stored = tipRepository.findContent(userId, date, KIND_REST)
                .map(json -> parse(json, KIND_REST, day));
        if (stored.isPresent()) {
            return stored.get();
        }

        TodayResponse today = trainingService.today(timeZone, now);
        if (today.plan() == null || !"REST".equals(today.plan().status())) {
            return new CoachTipResponse("NOT_REST", KIND_REST, day, null, List.of());
        }
        if (!client.isConfigured() || settings.globalBudgetExhausted()
                || !tipRepository.claimAttempt(userId, date, KIND_REST, null, RETRY_AFTER)) {
            return CoachTipResponse.unavailable(KIND_REST, day);
        }

        String model = settings.modelFor(userId, Feature.COACH, null);
        try {
            Completion completion = client.complete(new AiModelClient.Request(
                    model,
                    REST_SYSTEM,
                    List.of(Turn.user(restMessage(contextRepository.load(userId), today, date))),
                    MAX_TOKENS,
                    properties.reasoningEffortFor(Feature.COACH),
                    "rest_day_tip",
                    schema(),
                    settings.strictJson(model),
                    List.of(),
                    AiModelClient.ToolChoice.NONE));
            aiRepository.recordUsage(userId, FEATURE, model, completion.inputTokens(), completion.outputTokens());
            if (completion.stopReason() == StopReason.REFUSAL || completion.stopReason() == StopReason.MAX_TOKENS) {
                return CoachTipResponse.unavailable(KIND_REST, day);
            }
            CoachTipResponse tip = parse(completion.text(), KIND_REST, day);
            if ("READY".equals(tip.status())) {
                tipRepository.saveContent(userId, date, KIND_REST, toJson(tip), completion.model());
            }
            return tip;
        } catch (AiUnavailableException unavailable) {
            log.info("Rest-day tip unavailable: {}", unavailable.getMessage());
            return CoachTipResponse.unavailable(KIND_REST, day);
        }
    }

    /**
     * D5: consejo corto para antes de entrenar (que comer y cuantas horas antes, segun el objetivo), escrito por
     * la IA para el recordatorio push. Lo genera una vez por dia (si {@code generate}) y lo guarda; vacio si la
     * IA no esta disponible, no hay cupo o fallo: entonces el aviso sale sin consejo. No depende del pedido.
     */
    public Optional<String> preWorkoutTip(UUID userId, LocalDate date, RoutineResponse routine, RoutineDayResponse day,
                                          java.time.LocalTime trainingTime, boolean generate) {
        UUID dayId = UUID.fromString(day.id());
        Optional<CoachTipRepository.StoredTip> stored = tipRepository.findTip(userId, date, KIND_PRE_WORKOUT);
        if (stored.isPresent()) {
            // Escrito para otro dia de rutina (cambio lo que toca): mejor sin consejo que uno equivocado.
            return dayId.equals(stored.get().routineDayId()) ? parsePreWorkout(stored.get().content()) : Optional.empty();
        }
        if (!generate || !client.isConfigured() || settings.globalBudgetExhausted()
                || !tipRepository.claimAttempt(userId, date, KIND_PRE_WORKOUT, dayId, RETRY_AFTER)) {
            return Optional.empty();
        }
        String model = settings.modelFor(userId, Feature.COACH, null);
        try {
            Completion completion = client.complete(new AiModelClient.Request(
                    model,
                    PRE_WORKOUT_SYSTEM,
                    List.of(Turn.user(preWorkoutMessage(contextRepository.load(userId), routine, day, trainingTime))),
                    300,
                    properties.reasoningEffortFor(Feature.COACH),
                    "pre_workout_tip",
                    preWorkoutSchema(),
                    settings.strictJson(model),
                    List.of(),
                    AiModelClient.ToolChoice.NONE));
            aiRepository.recordUsage(userId, FEATURE, model, completion.inputTokens(), completion.outputTokens());
            if (completion.stopReason() == StopReason.REFUSAL || completion.stopReason() == StopReason.MAX_TOKENS) {
                return Optional.empty();
            }
            Optional<String> tip = parsePreWorkout(completion.text());
            tip.ifPresent(text -> {
                ObjectNode root = JSON.createObjectNode();
                root.put("text", text);
                tipRepository.saveContent(userId, date, KIND_PRE_WORKOUT, root.toString(), completion.model());
            });
            return tip;
        } catch (AiUnavailableException unavailable) {
            log.info("Pre-workout tip unavailable: {}", unavailable.getMessage());
            return Optional.empty();
        }
    }

    static final String PRE_WORKOUT_SYSTEM = """
            Eres Locomotora, el coach de una app de entrenamiento de fuerza. Escribes el consejo que acompaña al \
            aviso de «hoy toca entrenar»: una o dos frases, máximo 170 caracteres, para llegar bien al \
            entrenamiento. Di qué comer antes y cuántas horas antes según su objetivo y la hora de entrenar; si \
            entra, un detalle de hidratación o de calentamiento para lo que toca. Español neutro, con tildes, \
            tuteando con «tú» (nunca «vos»), sin markdown ni emojis. Respeta sus preferencias de alimentación y \
            sus precauciones. No das consejos médicos. No uses su nombre ni datos que no estén en el mensaje. \
            Respondes solo con el JSON pedido.""";

    static String preWorkoutMessage(UserContext context, RoutineResponse routine, RoutineDayResponse day,
                                    java.time.LocalTime trainingTime) {
        StringBuilder text = new StringBuilder();
        text.append("Perfil del usuario:\n").append(context.coachPrompt()).append('\n');
        text.append("\nHoy entrena ").append(safe(day.title())).append(" de la rutina ").append(safe(routine.title()))
                .append(" a las ").append(trainingTime).append(".\n");
        List<String> exercises = day.exercises().stream().limit(6).map(exercise -> safe(exercise.name())).toList();
        if (!exercises.isEmpty()) {
            text.append("Ejercicios: ").append(String.join(", ", exercises)).append(".\n");
        }
        text.append("\nEscribe el consejo para antes de entrenar.");
        return text.toString();
    }

    static Map<String, Object> preWorkoutSchema() {
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("text"),
                "properties", Map.of("text", Map.of("type", "string")));
    }

    /** Texto del consejo, sin markdown y recortado; vacio si no hay. */
    static Optional<String> parsePreWorkout(String json) {
        JsonNode root = ExerciseGuideService.readJson(json);
        if (root == null) {
            return Optional.empty();
        }
        String text = clip(root.path("text").asText("").replace("**", "").replace("*", ""), PRE_WORKOUT_MAX);
        return text.length() < 20 ? Optional.empty() : Optional.of(text);
    }

    // ------------------------------------------------------------------ prompt

    static final String REST_SYSTEM = """
            Eres Locomotora, el coach de una app de entrenamiento de fuerza. Hoy el usuario tiene día de descanso \
            de su rutina. Le escribes un consejo breve y personal para aprovecharlo: cómo descansar bien hoy y qué \
            comer hoy según su objetivo, su peso y lo que entrenó o le toca entrenar. Español neutro, con tildes, \
            tuteando con «tú» (nunca «vos»). Frases cortas y concretas, con cantidades cuando ayuden (gramos de \
            proteína, litros de agua, horas de sueño, minutos de caminata). Respeta sus preferencias de alimentación \
            y sus precauciones; si tiene lesiones, no propongas nada que cargue esa zona. No das consejos médicos ni \
            diagnósticos. No uses su nombre ni datos que no estén en el mensaje. Respondes solo con el JSON pedido.""";

    static String restMessage(UserContext context, TodayResponse today, LocalDate date) {
        StringBuilder text = new StringBuilder();
        text.append("Hoy es ").append(weekday(date)).append(".\n");
        text.append("\nPerfil del usuario:\n").append(context.coachPrompt()).append('\n');

        RoutineResponse routine = today.routine();
        if (routine != null) {
            text.append("\nRutina actual: ").append(safe(routine.title())).append('\n');
            String schedule = routine.days().stream()
                    .filter(day -> day.weekdays() != null && !day.weekdays().isEmpty())
                    .map(day -> safe(day.title()) + " (" + day.weekdays().stream()
                            .map(CoachTipService::weekdayName).collect(Collectors.joining(", ")) + ")")
                    .collect(Collectors.joining("; "));
            if (!schedule.isEmpty()) {
                text.append("Días de entrenamiento: ").append(schedule).append('\n');
            }
        }

        List<String> done = today.week().sessions().stream()
                .map(session -> safe(session.dayTitle() == null ? "entrenamiento libre" : session.dayTitle())
                        + " (" + weekday(LocalDate.parse(session.date())) + ")")
                .toList();
        text.append("Entrenado esta semana: ").append(done.isEmpty() ? "nada todavía" : String.join(", ", done)).append('\n');

        TodayResponse.Plan plan = today.plan();
        if (plan != null && plan.todaySkipped() && routine != null) {
            dayTitle(routine, plan.todayDayId()).ifPresent(title ->
                    text.append("Hoy le tocaba ").append(title).append(", pero decidió descansar.\n"));
        }
        if (plan != null && plan.next() != null && routine != null) {
            Optional<RoutineDayResponse> next = day(routine, plan.next().dayId());
            if (next.isPresent()) {
                LocalDate nextDate = LocalDate.parse(plan.next().date());
                String when = nextDate.equals(date.plusDays(1)) ? "mañana" : "el " + weekday(nextDate);
                text.append("Próximo entrenamiento: ").append(safe(next.get().title())).append(", ").append(when);
                List<String> exercises = next.get().exercises().stream().limit(5).map(exercise -> safe(exercise.name())).toList();
                if (!exercises.isEmpty()) {
                    text.append(" (").append(String.join(", ", exercises)).append(')');
                }
                text.append(".\n");
            }
        }
        text.append("""

                Escribe: un titular de hasta 60 caracteres que motive a descansar bien; y 2 o 3 ideas de hasta 160 \
                caracteres cada una, con su tema: una para descansar o recuperarse hoy (REST, SLEEP o MOBILITY) y \
                una para comer hoy según su objetivo (FOOD); si suma, una sobre hidratación (HYDRATION) o para \
                llegar bien al próximo entrenamiento.""");
        return text.toString();
    }

    static Map<String, Object> schema() {
        Map<String, Object> point = Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("topic", "text"),
                "properties", Map.of(
                        "topic", Map.of("type", "string", "enum", List.copyOf(TOPICS)),
                        "text", Map.of("type", "string")));
        return Map.of(
                "type", "object",
                "additionalProperties", false,
                "required", List.of("headline", "points"),
                "properties", Map.of(
                        "headline", Map.of("type", "string"),
                        "points", Map.of("type", "array", "minItems", 2, "maxItems", 3, "items", point)));
    }

    // ------------------------------------------------------------------ respuesta

    /** Consejo validado; UNAVAILABLE si no alcanza (sin titular o con menos de 2 ideas). */
    static CoachTipResponse parse(String text, String kind, String date) {
        JsonNode root = ExerciseGuideService.readJson(text);
        if (root == null) {
            return CoachTipResponse.unavailable(kind, date);
        }
        String headline = clip(root.path("headline").asText(""), 80);
        List<CoachTipResponse.Point> points = new ArrayList<>();
        for (JsonNode item : root.path("points")) {
            String topic = item.path("topic").asText("").trim().toUpperCase(Locale.ROOT);
            String body = clip(item.path("text").asText(""), 220);
            if (!body.isEmpty() && points.size() < 3) {
                points.add(new CoachTipResponse.Point(TOPICS.contains(topic) ? topic : "REST", body));
            }
        }
        if (headline.isEmpty() || points.size() < 2) {
            return CoachTipResponse.unavailable(kind, date);
        }
        return new CoachTipResponse("READY", kind, date, headline, List.copyOf(points));
    }

    private static String toJson(CoachTipResponse tip) {
        ObjectNode root = JSON.createObjectNode();
        root.put("headline", tip.headline());
        ArrayNode points = root.putArray("points");
        tip.points().forEach(point -> points.addObject().put("topic", point.topic()).put("text", point.text()));
        return root.toString();
    }

    private static Optional<RoutineDayResponse> day(RoutineResponse routine, String dayId) {
        return dayId == null ? Optional.empty() : routine.days().stream().filter(day -> dayId.equals(day.id())).findFirst();
    }

    private static Optional<String> dayTitle(RoutineResponse routine, String dayId) {
        return day(routine, dayId).map(day -> safe(day.title()));
    }

    private static String weekday(LocalDate date) {
        return date.getDayOfWeek().getDisplayName(TextStyle.FULL, SPANISH);
    }

    private static String weekdayName(Integer isoWeekday) {
        return java.time.DayOfWeek.of(isoWeekday).getDisplayName(TextStyle.FULL, SPANISH);
    }

    /** Textos escritos por el usuario: sin datos personales y en una linea. */
    private static String safe(String value) {
        String text = PersonalDataFilter.redact(value == null ? "" : value);
        return clip(text == null ? "" : text, 60);
    }

    private static String clip(String value, int max) {
        String text = value == null ? "" : value.replaceAll("\\s+", " ").trim();
        return text.length() <= max ? text : text.substring(0, max - 1).trim() + "…";
    }
}

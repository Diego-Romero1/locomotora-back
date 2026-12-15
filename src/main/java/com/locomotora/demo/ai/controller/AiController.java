package com.locomotora.demo.ai.controller;

import com.locomotora.demo.ai.dto.CoachTipResponse;
import com.locomotora.demo.ai.dto.ExerciseGuideResponse;
import com.locomotora.demo.ai.dto.AiModelsResponse;
import com.locomotora.demo.ai.dto.AiPreferencesRequest;
import com.locomotora.demo.ai.dto.ChatRequest;
import com.locomotora.demo.ai.dto.ChatResponse;
import com.locomotora.demo.ai.dto.ConversationResponse;
import com.locomotora.demo.ai.dto.GeneratedRoutineResponse;
import com.locomotora.demo.ai.dto.MessageResponse;
import com.locomotora.demo.ai.dto.RecommendationResponse;
import com.locomotora.demo.ai.dto.RoutineGenerationRequest;
import com.locomotora.demo.ai.service.CoachTipService;
import com.locomotora.demo.ai.service.ExerciseGuideService;
import com.locomotora.demo.ai.service.AiConversationService;
import com.locomotora.demo.ai.service.AiService;
import com.locomotora.demo.ai.service.AiSettingsService;
import com.locomotora.demo.ai.service.RoutineGenerationService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class AiController {
    private final AiService aiService;
    private final AiConversationService aiConversationService;
    private final AiSettingsService aiSettingsService;
    private final RoutineGenerationService routineGenerationService;
    private final ExerciseGuideService exerciseGuideService;
    private final CoachTipService coachTipService;

    public AiController(
            AiService aiService,
            AiConversationService aiConversationService,
            AiSettingsService aiSettingsService,
            RoutineGenerationService routineGenerationService,
            ExerciseGuideService exerciseGuideService,
            CoachTipService coachTipService
    ) {
        this.aiService = aiService;
        this.aiConversationService = aiConversationService;
        this.aiSettingsService = aiSettingsService;
        this.routineGenerationService = routineGenerationService;
        this.exerciseGuideService = exerciseGuideService;
        this.coachTipService = coachTipService;
    }

    /**
     * "Detalles con video": consejos de tecnica generados con IA y un video corto de YouTube que muestra
     * exactamente el ejercicio. Se guarda por ejercicio: solo la primera vez llama a la IA y a YouTube.
     */
    @GetMapping("/exercises/{id}/guide")
    public ExerciseGuideResponse exerciseGuide(@PathVariable java.util.UUID id) {
        return exerciseGuideService.guide(id);
    }

    /**
     * El video no cargo en la app. El backend confirma con YouTube que de verdad no esta y, si es asi, pasa a
     * la siguiente alternativa (o busca otro). Ver notice en la respuesta.
     */
    @PostMapping("/exercises/{id}/guide/video-unavailable")
    public ExerciseGuideResponse exerciseVideoUnavailable(
            @PathVariable java.util.UUID id,
            @Valid @RequestBody VideoUnavailableRequest request
    ) {
        return exerciseGuideService.reportUnavailable(id, request.videoId());
    }

    /** videoId: el video que no cargo; errorCode: el codigo del reproductor (solo para el registro). */
    public record VideoUnavailableRequest(
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 20) String videoId,
            Integer errorCode
    ) {
    }

    /** Modelos de IA disponibles y el que usa el usuario para el coach y para rutinas. */
    @GetMapping("/ai/models")
    public AiModelsResponse models() {
        return aiSettingsService.models();
    }

    @PutMapping("/ai/preferences")
    public AiModelsResponse updatePreferences(@RequestBody AiPreferencesRequest request) {
        return aiSettingsService.updatePreferences(request);
    }

    /** Borrador de rutina generado con IA. No se guarda; 503 si la IA no esta configurada. */
    @PostMapping("/routines/generate")
    public GeneratedRoutineResponse generateRoutine(@Valid @RequestBody RoutineGenerationRequest request) {
        return routineGenerationService.generate(request);
    }

    @GetMapping("/ai/conversations")
    public List<ConversationResponse> conversations() {
        return aiConversationService.conversations();
    }

    @GetMapping("/ai/conversations/{id}/messages")
    public List<MessageResponse> messages(@PathVariable UUID id) {
        return aiConversationService.messages(id);
    }

    /** Borra una conversacion propia con todos sus mensajes. 204; 404 si no existe o es de otro usuario. */
    @DeleteMapping("/ai/conversations/{id}")
    public ResponseEntity<Void> deleteConversation(@PathVariable UUID id) {
        aiConversationService.delete(id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/ai/chat")
    public ChatResponse chat(@Valid @RequestBody ChatRequest request) {
        return aiService.chat(request);
    }

    /**
     * D3: consejo del coach para el dia de descanso (como descansar y comer segun el perfil). Se genera una vez
     * por dia; si la IA no esta disponible responde UNAVAILABLE y la app no muestra texto fijo.
     */
    @GetMapping("/today/coach-tip")
    public CoachTipResponse coachTip(@RequestParam(required = false) String tz) {
        return coachTipService.restTip(tz, java.time.Instant.now());
    }

    @GetMapping("/ai/recommendations")
    public List<RecommendationResponse> recommendations() {
        return aiService.recommendations();
    }
}

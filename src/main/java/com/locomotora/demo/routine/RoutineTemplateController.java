package com.locomotora.demo.routine;

import com.locomotora.demo.common.CurrentUser;
import com.locomotora.demo.routine.dto.RoutineResponse;
import com.locomotora.demo.routine.template.RoutineTemplateService;
import java.util.List;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Plantillas de rutinas. La vista previa y la copia salen adaptadas al perfil; con {@code original=true}, tal
 * como estan escritas.
 */
@RestController
public class RoutineTemplateController {
    private final RoutineTemplateService service;

    public RoutineTemplateController(RoutineTemplateService service) {
        this.service = service;
    }

    @GetMapping("/routines/templates")
    public List<RoutineResponse> templates(@RequestParam(required = false) String goal) {
        return service.list(goal, CurrentUser.id());
    }

    @GetMapping("/routines/templates/{id}")
    public RoutineResponse template(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean original) {
        return service.preview(id, original, CurrentUser.id());
    }

    @GetMapping("/routines/recommendation")
    public RoutineResponse recommendation() {
        return service.recommendation(CurrentUser.id());
    }

    @GetMapping("/routines/recommendations")
    public List<RoutineResponse> recommendations(@RequestParam(defaultValue = "3") int limit) {
        return service.recommendations(limit, CurrentUser.id());
    }

    @PostMapping("/routines/templates/{id}/use")
    public RoutineResponse useTemplate(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean original) {
        return service.use(id, original, CurrentUser.id());
    }

    @PostMapping("/routines/recommendation/use")
    public RoutineResponse useRecommendation() {
        return service.useRecommendation(CurrentUser.id());
    }
}

package com.locomotora.demo.routine;

import com.locomotora.demo.routine.dto.LastPerformanceResponse;
import com.locomotora.demo.routine.dto.TodayResponse;
import com.locomotora.demo.routine.service.TrainingService;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TrainingController {
    private final TrainingService trainingService;

    public TrainingController(TrainingService trainingService) {
        this.trainingService = trainingService;
    }

    /** Pantalla Hoy. {@code tz} es la zona horaria IANA del telefono (por defecto UTC). */
    @GetMapping("/today")
    public TodayResponse today(@RequestParam(required = false) String tz) {
        return trainingService.today(tz, Instant.now());
    }

    /** D2: saltar el dia que tocaba en {@code date} (por defecto hoy). Responde Hoy actualizado. */
    @PostMapping("/today/skips")
    public TodayResponse skip(@Valid @RequestBody SkipRequest request, @RequestParam(required = false) String tz) {
        return trainingService.skipDay(request.routineDayId(), request.date(), true, tz, Instant.now());
    }

    /** D2: deshacer "Saltar". */
    @DeleteMapping("/today/skips")
    public TodayResponse unskip(@RequestParam UUID routineDayId, @RequestParam(required = false) String date,
                                @RequestParam(required = false) String tz) {
        return trainingService.skipDay(routineDayId, date, false, tz, Instant.now());
    }

    public record SkipRequest(@NotNull UUID routineDayId, String date) {
    }

    /** {@code ids} separados por coma. */
    @GetMapping("/exercises/last-performance")
    public List<LastPerformanceResponse> lastPerformance(@RequestParam List<UUID> ids) {
        return trainingService.lastPerformance(ids);
    }
}

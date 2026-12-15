package com.locomotora.demo.reminder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ReminderController {
    static final String CRON_HEADER = "X-Cron-Secret";

    private final ReminderService reminderService;
    private final String cronSecret;

    public ReminderController(ReminderService reminderService, @Value("${locomotora.reminders.cron-secret:}") String cronSecret) {
        this.reminderService = reminderService;
        this.cronSecret = cronSecret == null ? "" : cronSecret.trim();
    }

    /** Recordatorios del usuario (Perfil → Recordatorios). */
    @GetMapping("/me/reminders")
    public ReminderService.SettingsResponse settings() {
        return reminderService.settings();
    }

    @PutMapping("/me/reminders")
    public ReminderService.SettingsResponse update(@RequestBody ReminderService.SettingsRequest request) {
        return reminderService.updateSettings(request);
    }

    /** La app registra su token de Expo Push (y la zona horaria del telefono) al abrir. */
    @PostMapping("/me/push-devices")
    public ReminderService.SettingsResponse registerDevice(@RequestBody ReminderService.DeviceRequest request) {
        return reminderService.registerDevice(request);
    }

    /** Al cerrar sesion: ese telefono deja de recibir avisos de esta cuenta. */
    @DeleteMapping("/me/push-devices")
    public ResponseEntity<Void> unregisterDevice(@RequestParam String token) {
        reminderService.unregisterDevice(token);
        return ResponseEntity.noContent().build();
    }

    /**
     * Lo llama un cron externo cada hora para despertar al servidor (Render gratis se duerme) y revisar los
     * avisos. Pide la cabecera {@value #CRON_HEADER}; sin secreto configurado no existe. Responde enseguida y
     * revisa en segundo plano (la IA puede tardar).
     */
    @RequestMapping(value = "/internal/reminders/tick", method = {RequestMethod.GET, RequestMethod.POST})
    public ResponseEntity<Map<String, String>> tick(@RequestHeader(value = CRON_HEADER, required = false) String secret) {
        if (cronSecret.isEmpty()) {
            return ResponseEntity.notFound().build();
        }
        if (secret == null || !MessageDigest.isEqual(cronSecret.getBytes(StandardCharsets.UTF_8),
                secret.trim().getBytes(StandardCharsets.UTF_8))) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        CompletableFuture.runAsync(() -> reminderService.tick(Instant.now()));
        return ResponseEntity.accepted().body(Map.of("status", "checking"));
    }
}

package com.locomotora.demo.reminder;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Envio por Expo Push (que entrega en Android via FCM). Sin clave propia: alcanza con el token del telefono;
 * {@code EXPO_ACCESS_TOKEN} solo si en Expo se activa "enhanced security" para push.
 */
@Component
public class ExpoPushClient {
    static final String URL = "https://exp.host/--/api/v2/push/send";
    public static final String CHANNEL = "reminders";
    private static final Logger log = LoggerFactory.getLogger(ExpoPushClient.class);

    private final RestClient restClient;
    private final String accessToken;

    @Autowired
    public ExpoPushClient(@Value("${locomotora.push.expo-access-token:}") String accessToken, RestClient.Builder builder) {
        this(accessToken, builder.requestFactory(requestFactory()).build());
    }

    ExpoPushClient(String accessToken, RestClient restClient) {
        this.accessToken = accessToken == null ? "" : accessToken.trim();
        this.restClient = restClient;
    }

    private static JdkClientHttpRequestFactory requestFactory() {
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build());
        factory.setReadTimeout(Duration.ofSeconds(15));
        return factory;
    }

    public record Message(String title, String body, Map<String, Object> data) {
    }

    /** {@code delivered}: tokens que Expo acepto; {@code invalid}: tokens que ya no existen (se borran). */
    public record Result(List<String> delivered, List<String> invalid) {
    }

    public Result send(List<String> tokens, Message message) {
        if (tokens.isEmpty()) {
            return new Result(List.of(), List.of());
        }
        List<Map<String, Object>> body = tokens.stream()
                .map(token -> Map.<String, Object>of(
                        "to", token,
                        "title", message.title(),
                        "body", message.body(),
                        "sound", "default",
                        "priority", "high",
                        "channelId", CHANNEL,
                        "data", message.data()))
                .toList();
        try {
            RestClient.RequestBodySpec request = restClient.post()
                    .uri(URL)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON);
            if (!accessToken.isEmpty()) {
                request = request.header("Authorization", "Bearer " + accessToken);
            }
            JsonNode response = request.body(body).retrieve().body(JsonNode.class);
            return parse(tokens, response);
        } catch (RestClientException failure) {
            log.warn("Expo push failed: {}", failure.getMessage());
            return new Result(List.of(), List.of());
        }
    }

    /** Un ticket por mensaje, en el mismo orden. */
    static Result parse(List<String> tokens, JsonNode response) {
        List<String> delivered = new ArrayList<>();
        List<String> invalid = new ArrayList<>();
        JsonNode tickets = response == null ? null : response.path("data");
        if (tickets == null || !tickets.isArray()) {
            return new Result(delivered, invalid);
        }
        for (int index = 0; index < tickets.size() && index < tokens.size(); index++) {
            JsonNode ticket = tickets.get(index);
            if ("ok".equals(ticket.path("status").asText())) {
                delivered.add(tokens.get(index));
            } else if ("DeviceNotRegistered".equals(ticket.path("details").path("error").asText())) {
                invalid.add(tokens.get(index));
            } else {
                log.info("Expo push ticket error: {}", ticket.path("message").asText());
            }
        }
        return new Result(delivered, invalid);
    }
}

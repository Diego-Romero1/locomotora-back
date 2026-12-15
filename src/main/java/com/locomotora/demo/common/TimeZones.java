package com.locomotora.demo.common;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Zona horaria que manda el telefono ({@code tz}); invalida o vacia = UTC. */
public final class TimeZones {
    private TimeZones() {
    }

    public static ZoneId parse(String timeZone) {
        if (timeZone == null || timeZone.isBlank()) {
            return ZoneOffset.UTC;
        }
        try {
            return ZoneId.of(timeZone.trim());
        } catch (DateTimeException exception) {
            return ZoneOffset.UTC;
        }
    }

    /** Cabecera que la app manda en todos los pedidos con la zona del telefono (D4). */
    public static final String HEADER = "X-Time-Zone";

    /** Zona del pedido en curso (cabecera {@value #HEADER}); fuera de un pedido o sin cabecera, UTC. */
    public static ZoneId ofCurrentRequest() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            return parse(attributes.getRequest().getHeader(HEADER));
        }
        return ZoneOffset.UTC;
    }
}

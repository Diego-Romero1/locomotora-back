package com.locomotora.demo.routine.dto;

import com.locomotora.demo.routine.template.TemplateChange;
import java.util.List;

/**
 * Datos propios de una plantilla (T2). {@code place}: donde se hace (FULL_GYM, BASIC_GYM, HOME_EQUIPPED,
 * HOME_NONE, HOME_KETTLEBELL); {@code focus}: GLUTES o null; {@code matches}: en que coincide con el perfil
 * (GOAL, DAYS, LEVEL); {@code changes}: que se ajusto para el usuario, vacio en la lista y en la original;
 * {@code needs}: apoyos que hacen falta en casa (BAR, DIP_BARS, BENCH), vacio en la lista y para quien va al gimnasio.
 */
public record TemplateInfo(String place, String focus, List<String> matches, boolean original,
                           List<TemplateChange> changes, List<String> needs) {
}

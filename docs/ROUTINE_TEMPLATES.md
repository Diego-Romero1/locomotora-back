# Plantillas de rutinas

Actualizado: 2026-12-24 (T1 a T4)

36 plantillas globales (7 de V6 y 29 de V31) para los cinco objetivos, en gimnasio, con barra y mancuernas, en casa y con
kettlebell. El servidor recomienda una según el perfil y la **adapta**: cambia los ejercicios que la persona no puede hacer
y recorta los días que no entran en su tiempo.

## Modelo

No hay tabla de plantillas: son filas de `routines` con `user_id = NULL`, `source = 'TEMPLATE'` y `template_key`.

- `template_place` (V31): `FULL_GYM`, `BASIC_GYM`, `HOME_EQUIPPED`, `HOME_NONE` o `HOME_KETTLEBELL`.
- `template_focus` (V31): `GLUTES` o `NULL`. Las que tienen foco solo se recomiendan a quien lo eligió
  (`user_profiles.training_focus`); en la lista aparecen siempre.
- `exercises.measure` (V31): `REPS` o `SECONDS` (planchas). Es del ejercicio, así vale también para rutinas ya creadas.

Las plantillas nuevas se escriben en `tools/routine-templates/templates.txt` (ver su README).

## Código (`routine/template/`)

| Clase                       | Qué hace                                                                    |
| --------------------------- | --------------------------------------------------------------------------- |
| `RoutineTemplateService`    | Lista, vista previa, recomendación y copia; normaliza el perfil             |
| `RoutineTemplateRepository` | Carga todas las plantillas en dos consultas; inserta la copia               |
| `TemplateRecommender`       | Ordena por puntos en contra (puro)                                          |
| `TemplateAdapter`           | Reemplaza y recorta; devuelve los cambios (puro)                            |
| `TemplateRules`             | Si alguien puede hacer un ejercicio: equipo, apoyo, lesión, salud           |
| `SwapCatalog`               | Lee `routine-swaps.tsv`: escaleras de reemplazo, editables sin migración    |

## Recomendación

Nunca ofrece una plantilla de nivel superior. Con una condición de salud o menos de 18 años, el nivel baja uno.

| Motivo                              | Puntos en contra       |
| ----------------------------------- | ---------------------- |
| Otro objetivo                       | 35 o 45 si es parecido, 70 si no |
| Ejercicios que no puede hacer       | hasta 60               |
| Día de más / de menos               | 14 / 8 cada uno        |
| Nivel por debajo del suyo           | 12 por nivel           |
| Desaprovecha el equipo              | 10 por escalón         |
| Se pasa de tiempo / sobra tiempo    | hasta 20 / hasta 6     |
| Otra división que la preferida      | 8                      |
| Eligió foco y la plantilla no lo tiene | 25                  |

## Adaptación

1. Reemplaza lo que pide equipo que no tiene, carga una zona lesionada o es un salto con una condición de salud. Baja por
   la escalera del movimiento y, si no alcanza, pasa a un movimiento vecino. Sin candidato, el ejercicio se quita.
2. Si el día se pasa más del 10% del tiempo, quita accesorios del final (quedan cuatro) y después series (quedan dos).

En casa sin equipo tampoco se dan por hechas la barra ni las paralelas: las dominadas, los fondos y el remo invertido se
cambian. Con algo de equipo se dejan y la rutina avisa (`needs`). Un banco en casa nunca se da por hecho.

Sin equipo o sin minutos en el perfil, no se ajusta por eso. `?original=true` devuelve la plantilla sin tocar.

## En la app (T3 y T4)

- **Nueva rutina › Para ti:** tres sugerencias con lo que coincide (objetivo, días, nivel). La primera es la más indicada;
  las otras prefieren plantillas escritas para donde entrena.
- **Plantillas:** todas, por objetivo, con filtros de objetivo, lugar, nivel y días.
- **Vista previa:** ajustada al perfil, con el resumen por motivo, "Ver cambios", "En lugar de…" en cada reemplazo y "Ver
  original". "Usar" y "Personalizar" toman la versión que se está viendo. En casa avisa si hace falta barra, paralelas o banco.
- **Onboarding:** el plan final es la recomendada, ya ajustada, con lo que coincide y "Ver cambios". "Antes de empezar" avisa
  si es de otro objetivo, si no tiene los días que eligió o, con algo de equipo en casa, si hace falta barra o paralelas. Solo propone la IA como primera
  opción si el plan llega con algo que no puede hacer (servidor anterior a T2).
- **Segundos:** `features/exercises/measure.ts`. El historial solo trae el id, así que mira la unidad en el catálogo.
- **Kcal:** una plancha cuenta sus segundos a 2,8 MET (Compendio 2024, código 02024), sin sumar el lastre. Es el modelo de
  energía v2: al arrancar, el servidor recalcula las sesiones guardadas con la v1.
- **Descanso típico:** en una plancha se descuentan sus segundos, no 4 s por repetición (`timed` en `TrainingInsights` y
  `trainingInsights.ts`). Se calcula al pedir la sesión: las viejas también se corrigen.
- **Foco:** Perfil › Objetivo y nivel.

Con un servidor anterior a T2, la app muestra solo la recomendada y no ofrece el filtro de lugar.

## Pendiente

- Los nombres de plantillas y ejercicios están solo en español.
- Pocas plantillas de 2, 5 y 6 días fuera de ganar músculo, y ninguna avanzada para casa.

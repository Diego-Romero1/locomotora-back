# Plantillas de rutinas

`templates.txt` tiene las 29 plantillas de V31, una por bloque: cabecera, descripción, formato que la inspiró y días.
`python3 build_templates.py` genera `V31__routine_templates.sql` con `V31.template.sql` como molde.

Reglas que revisa `RoutineTemplateMigrationTest`:

- Cada ejercicio existe en el catálogo global y no supera el nivel de la plantilla. Única excepción: el peso muerto
  de `STR3_5X5`, con una sola serie.
- Todo se puede hacer con el equipo del lugar de la plantilla.

Una vez publicada, V31 no se edita: un cambio va en una migración nueva.

Los reemplazos al adaptar una plantilla no están en la base sino en `src/main/resources/routine-swaps.tsv`, y se pueden
editar sin migración.

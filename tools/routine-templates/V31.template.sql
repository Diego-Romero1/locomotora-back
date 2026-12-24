-- T1 · Plantillas de rutinas. GENERADO por tools/routine-templates/build_templates.py: no editar a mano.

-- 1) Donde se hace cada plantilla, su foco opcional y el foco que elige el usuario.
ALTER TABLE routines
    ADD COLUMN template_place varchar(40),
    ADD COLUMN template_focus varchar(40),
    ADD CONSTRAINT routines_template_place_check CHECK (
        template_place IS NULL
        OR template_place IN ('FULL_GYM', 'BASIC_GYM', 'HOME_EQUIPPED', 'HOME_NONE', 'HOME_KETTLEBELL')),
    ADD CONSTRAINT routines_template_focus_check CHECK (template_focus IS NULL OR template_focus IN ('GLUTES'));

UPDATE routines SET template_place = 'FULL_GYM' WHERE user_id IS NULL AND source = 'TEMPLATE';

ALTER TABLE user_profiles
    ADD COLUMN training_focus varchar(40),
    ADD CONSTRAINT user_profiles_training_focus_check CHECK (
        training_focus IS NULL OR training_focus IN ('BALANCED', 'GLUTES'));

-- 2) Unidad de las series: es propia del ejercicio (una plancha siempre se cuenta en segundos), asi vale
--    tambien para las rutinas que ya existen.
ALTER TABLE exercises
    ADD COLUMN measure varchar(20) NOT NULL DEFAULT 'REPS',
    ADD CONSTRAINT exercises_measure_check CHECK (measure IN ('REPS', 'SECONDS'));

UPDATE exercises SET measure = 'SECONDS', updated_at = now()
WHERE created_by_user_id IS NULL AND name IN ('Plancha', 'Plancha lateral', 'Cuerpo hueco (hollow hold)');

-- 3) Espalda en casa: el catalogo no tenia remo ni jalon con banda, ni opciones sin barra.
INSERT INTO exercises (name, name_en, category, primary_muscle_group, secondary_muscle_groups, equipment, difficulty,
                       exercise_type, mechanic, force_type, is_core, stress_zones, instructions)
VALUES
    ('Remo con banda', 'Band Row', 'Hipertrofia', 'Espalda', '["Bíceps"]', 'BAND', 'BEGINNER',
     'STRENGTH', 'COMPOUND', 'PULL', true, '[]',
     E'1. Siéntate con las piernas estiradas y pasa la banda por la planta de los pies.\n2. Con la espalda recta, lleva los codos hacia atrás y junta los omóplatos.\n3. Pausa y vuelve despacio sin redondear la espalda.'),
    ('Jalón con banda', 'Band Lat Pulldown', 'Hipertrofia', 'Espalda', '["Bíceps"]', 'BAND', 'BEGINNER',
     'STRENGTH', 'COMPOUND', 'PULL', true, '[]',
     E'1. Fija la banda en un punto alto y firme, y arrodíllate de frente. Tira un par de veces para comprobar que no se suelta.\n2. Baja los codos hacia las costillas sin inclinar el torso.\n3. Sube despacio hasta estirar los brazos.'),
    ('Remo con mochila', 'Backpack Row', 'Hipertrofia', 'Espalda', '["Bíceps"]', 'BODYWEIGHT', 'BEGINNER',
     'STRENGTH', 'COMPOUND', 'PULL', true, '["LOWER_BACK"]',
     E'1. Carga una mochila con libros o botellas y ciérrala bien. Inclina el torso con la espalda recta y las rodillas algo flexionadas.\n2. Lleva la mochila hacia el ombligo con los codos cerca del cuerpo.\n3. Pausa y baja despacio.'),
    ('Jalón boca abajo en el suelo', 'Prone Lat Pulldown', 'Hipertrofia', 'Espalda', '[]', 'BODYWEIGHT', 'BEGINNER',
     'STRENGTH', 'ISOLATION', 'PULL', true, '[]',
     E'1. Boca abajo, con los brazos estirados al frente y el pecho apenas separado del suelo.\n2. Lleva los codos hacia las costillas apretando la espalda, como en un jalón.\n3. Vuelve a estirar los brazos sin apoyar las manos.');

INSERT INTO exercise_muscle_shares (exercise_id, muscle, share)
SELECT e.id, core.muscle, core.share
FROM (VALUES
    ('Remo con banda', 'Espalda', 1.0), ('Remo con banda', 'Bíceps', 0.5),
    ('Jalón con banda', 'Espalda', 1.0), ('Jalón con banda', 'Bíceps', 0.5),
    ('Remo con mochila', 'Espalda', 1.0), ('Remo con mochila', 'Bíceps', 0.5),
    ('Jalón boca abajo en el suelo', 'Espalda', 1.0)
) AS core (name, muscle, share)
JOIN exercises e ON e.name = core.name AND e.created_by_user_id IS NULL;

-- 4) Plantillas.
CREATE TEMP TABLE new_templates (
    template_key varchar(120) PRIMARY KEY, title varchar(180) NOT NULL, description text NOT NULL,
    objective varchar(80) NOT NULL, difficulty varchar(40) NOT NULL, routine_split varchar(80) NOT NULL,
    template_place varchar(40) NOT NULL, template_focus varchar(40), days_per_week smallint NOT NULL,
    compound_rest integer NOT NULL, isolation_rest integer NOT NULL
) ON COMMIT DROP;
INSERT INTO new_templates VALUES
--HEADERS--;

CREATE TEMP TABLE new_template_days (template_key varchar(120), day_index smallint, title varchar(180)) ON COMMIT DROP;
INSERT INTO new_template_days VALUES
--DAYS--;

CREATE TEMP TABLE new_template_exercises (
    template_key varchar(120), day_index smallint, position smallint, name varchar(180),
    sets smallint, reps_min smallint, reps_max smallint
) ON COMMIT DROP;
INSERT INTO new_template_exercises VALUES
--EXERCISES--;

-- Un nombre mal escrito tiene que frenar la migracion, no dejar un dia incompleto.
DO $$
DECLARE missing text;
BEGIN
    SELECT string_agg(DISTINCT n.name, ', ') INTO missing
    FROM new_template_exercises n
    WHERE NOT EXISTS (SELECT 1 FROM exercises e WHERE e.name = n.name AND e.created_by_user_id IS NULL AND e.is_active);
    IF missing IS NOT NULL THEN
        RAISE EXCEPTION 'Ejercicios de plantillas que no estan en el catalogo: %', missing;
    END IF;
END $$;

INSERT INTO routines (user_id, title, description, objective, source, difficulty, days_per_week, is_active,
                      category_id, template_key, routine_split, template_place, template_focus)
SELECT NULL, t.title, t.description, t.objective, 'TEMPLATE', t.difficulty, t.days_per_week, true,
       (SELECT c.id FROM routine_categories c
        WHERE c.name = CASE t.objective
            WHEN 'BUILD_MUSCLE' THEN 'Hipertrofia'
            WHEN 'IMPROVE_STRENGTH' THEN 'Fuerza'
            ELSE NULL END
        ORDER BY c.created_at LIMIT 1),
       t.template_key, t.routine_split, t.template_place, t.template_focus
FROM new_templates t;

INSERT INTO routine_days (routine_id, day_index, title)
SELECT r.id, d.day_index, d.title
FROM new_template_days d
JOIN routines r ON r.template_key = d.template_key;

INSERT INTO routine_exercises (routine_day_id, exercise_id, position, sets, reps_min, reps_max, rest_seconds)
SELECT rd.id, e.id, n.position, n.sets, n.reps_min, n.reps_max,
       CASE WHEN e.mechanic = 'COMPOUND' THEN t.compound_rest ELSE t.isolation_rest END
FROM new_template_exercises n
JOIN new_templates t ON t.template_key = n.template_key
JOIN routines r ON r.template_key = n.template_key
JOIN routine_days rd ON rd.routine_id = r.id AND rd.day_index = n.day_index
JOIN exercises e ON e.name = n.name AND e.created_by_user_id IS NULL;

-- Minutos: el dia mas largo con la cuenta del editor de la app (40 s por serie + descanso, y 1 min por
-- ejercicio), redondeado hacia arriba a 5.
UPDATE routines r
SET estimated_duration_minutes = longest.minutes
FROM (
    SELECT day.routine_id, (ceil(max(day.seconds) / 60.0 / 5) * 5)::smallint AS minutes
    FROM (
        SELECT rd.routine_id, rd.id, sum(re.sets * (40 + re.rest_seconds) + 60) AS seconds
        FROM routine_days rd JOIN routine_exercises re ON re.routine_day_id = rd.id
        GROUP BY rd.routine_id, rd.id
    ) day
    GROUP BY day.routine_id
) longest
WHERE longest.routine_id = r.id AND r.template_key IN (SELECT template_key FROM new_templates);

"""Genera V30__exercise_muscle_shares.sql a partir de core_muscles.tsv."""

from pathlib import Path

HERE = Path(__file__).parent
TARGET = HERE.parents[1] / "src/main/resources/db/migration/V30__exercise_muscle_shares.sql"
MUSCLES = {
    "Pecho", "Espalda", "Lumbares", "Trapecio", "Hombros", "Cuello", "Bíceps", "Tríceps", "Antebrazos",
    "Abdomen", "Glúteos", "Cuádriceps", "Isquiotibiales", "Pantorrillas", "Aductores", "Abductores",
}


def quote(value: str) -> str:
    return "'" + value.replace("'", "''") + "'"


def rows():
    seen = set()
    for line in (HERE / "core_muscles.tsv").read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            continue
        name, main, helpers = line.split("\t")
        assert name not in seen, name
        seen.add(name)
        shares = [(main, "1.0")] + [(muscle, "0.5") for muscle in helpers.split(",") if muscle]
        assert len({muscle for muscle, _ in shares}) == len(shares), name
        for muscle, share in shares:
            assert muscle in MUSCLES, (name, muscle)
            yield f"    ({quote(name)}, {quote(muscle)}, {share})"


TARGET.write_text(
    f"""-- V1 · Series por musculo. GENERADO por tools/exercise-muscles/build_muscles.py: no editar a mano.
-- Cuanto suma una serie de cada ejercicio a cada musculo: 1 si es el principal, 0.5 si ayuda.
-- No cambia primary_muscle_group ni secondary_muscle_groups, que siguen describiendo el catalogo.
CREATE TABLE exercise_muscle_shares (
    exercise_id uuid NOT NULL REFERENCES exercises (id) ON DELETE CASCADE,
    muscle varchar(80) NOT NULL,
    share numeric(2, 1) NOT NULL,
    PRIMARY KEY (exercise_id, muscle),
    CONSTRAINT exercise_muscle_shares_share_check CHECK (share IN (0.5, 1.0))
);

-- 1) Ejercicios habituales: revisados a mano.
INSERT INTO exercise_muscle_shares (exercise_id, muscle, share)
SELECT e.id, core.muscle, core.share
FROM (VALUES
{(","+chr(10)).join(rows())}
) AS core (name, muscle, share)
JOIN exercises e ON e.name = core.name AND e.created_by_user_id IS NULL AND e.is_core;

-- 2) Resto del catalogo: el musculo principal suma 1 (abductores cuenta como gluteos). Los secundarios suman
--    0.5 solo en ejercicios compuestos y si la pareja esta en la lista: asi una sentadilla no suma a
--    pantorrillas ni un remo a hombros. Estiramientos y cardio no son series.
INSERT INTO exercise_muscle_shares (exercise_id, muscle, share)
SELECT e.id, CASE e.primary_muscle_group WHEN 'Abductores' THEN 'Glúteos' ELSE e.primary_muscle_group END, 1.0
FROM exercises e
WHERE e.created_by_user_id IS NULL
  AND e.primary_muscle_group IS NOT NULL AND e.primary_muscle_group <> ''
  AND e.exercise_type NOT IN ('STRETCHING', 'CARDIO')
  AND NOT EXISTS (SELECT 1 FROM exercise_muscle_shares s WHERE s.exercise_id = e.id);

INSERT INTO exercise_muscle_shares (exercise_id, muscle, share)
SELECT e.id, helper.muscle, 0.5
FROM exercises e
CROSS JOIN LATERAL jsonb_array_elements_text(e.secondary_muscle_groups) AS helper (muscle)
WHERE e.created_by_user_id IS NULL
  AND NOT e.is_core
  AND e.exercise_type NOT IN ('STRETCHING', 'CARDIO')
  AND e.mechanic = 'COMPOUND'
  AND (
      (e.primary_muscle_group, helper.muscle) IN (
          ('Pecho', 'Tríceps'), ('Pecho', 'Hombros'),
          ('Espalda', 'Bíceps'),
          ('Hombros', 'Tríceps'), ('Hombros', 'Trapecio'),
          ('Tríceps', 'Pecho'), ('Tríceps', 'Hombros'),
          ('Bíceps', 'Espalda'), ('Bíceps', 'Antebrazos'),
          ('Trapecio', 'Hombros'),
          ('Cuádriceps', 'Glúteos'),
          ('Glúteos', 'Isquiotibiales'), ('Glúteos', 'Cuádriceps'),
          ('Isquiotibiales', 'Glúteos'), ('Isquiotibiales', 'Lumbares'),
          ('Lumbares', 'Glúteos'), ('Lumbares', 'Isquiotibiales'))
      -- Levantamientos de cuerpo entero.
      OR (e.exercise_type IN ('OLYMPIC', 'STRONGMAN')
          AND helper.muscle IN ('Glúteos', 'Isquiotibiales', 'Cuádriceps', 'Lumbares', 'Trapecio', 'Hombros'))
  )
ON CONFLICT DO NOTHING;

-- Lo que se consulta: la tabla y, para los ejercicios propios (o uno global agregado sin revisar), solo el
-- musculo principal.
CREATE VIEW exercise_volume_muscles AS
SELECT s.exercise_id, s.muscle, s.share
FROM exercise_muscle_shares s
UNION ALL
SELECT e.id, CASE e.primary_muscle_group WHEN 'Abductores' THEN 'Glúteos' ELSE e.primary_muscle_group END, 1.0
FROM exercises e
WHERE e.primary_muscle_group IS NOT NULL AND e.primary_muscle_group <> ''
  AND e.exercise_type NOT IN ('STRETCHING', 'CARDIO')
  AND NOT EXISTS (SELECT 1 FROM exercise_muscle_shares s WHERE s.exercise_id = e.id);
""",
    encoding="utf-8",
)
print(TARGET.name)

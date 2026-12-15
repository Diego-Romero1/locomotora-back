-- D3/D5: consejo del coach del dia (descanso o antes de entrenar), generado con IA una vez por dia y guardado.
-- content null = el ultimo intento fallo (sin conexion o sin cupo): se reintenta pasado un rato, nunca se
-- reemplaza por un texto fijo.
CREATE TABLE coach_daily_tips (
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tip_date date NOT NULL,
    kind varchar(20) NOT NULL CHECK (kind IN ('REST', 'PRE_WORKOUT')),
    routine_day_id uuid REFERENCES routine_days(id) ON DELETE SET NULL,
    content jsonb,
    model varchar(100),
    attempted_at timestamptz NOT NULL DEFAULT now(),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, tip_date, kind)
);

-- Los consejos cuentan aparte del limite de mensajes del chat, pero suman al presupuesto diario de la app.
ALTER TABLE ai_usage DROP CONSTRAINT ai_usage_feature_check;
ALTER TABLE ai_usage ADD CONSTRAINT ai_usage_feature_check
    CHECK (feature IN ('COACH', 'ROUTINE', 'CATALOG', 'VIDEO_SEARCH', 'DAILY_TIP'));

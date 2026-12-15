-- D2 · "Saltar" un dia de rutina que tocaba en una fecha (por dia de la semana o pendiente de antes).
-- Lo usan Hoy y el aviso "Hoy toca": un dia saltado no se vuelve a sugerir ni se avisa.
CREATE TABLE routine_day_skips (
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    routine_day_id uuid NOT NULL REFERENCES routine_days(id) ON DELETE CASCADE,
    -- Fecha (en la zona del usuario) en que tocaba ese dia.
    occurrence_date date NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, routine_day_id, occurrence_date)
);

CREATE INDEX idx_routine_day_skips_user_date ON routine_day_skips (user_id, occurrence_date);

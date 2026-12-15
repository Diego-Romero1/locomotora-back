-- D1 · Dias de la semana por dia de rutina (ISO: 1 = lunes ... 7 = domingo).
-- Un dia de rutina puede ir en varios dias de la semana (A lunes y jueves); vacio = sin dia fijo,
-- y la rutina sigue con las vueltas de siempre. Que un dia de la semana tenga un solo dia de rutina
-- lo valida el servicio, porque abarca varias filas.
ALTER TABLE routine_days
    ADD COLUMN weekdays smallint[] NOT NULL DEFAULT '{}';

ALTER TABLE routine_days
    ADD CONSTRAINT routine_days_weekdays_check CHECK (weekdays <@ ARRAY[1, 2, 3, 4, 5, 6, 7]::smallint[]);

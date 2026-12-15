-- D5: recordatorio push "Hoy toca X" que manda el servidor (aunque no se abra la app).

-- Ajustes del usuario. La zona horaria la actualiza la app en cada apertura.
CREATE TABLE reminder_settings (
    user_id uuid PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
    enabled boolean NOT NULL DEFAULT true,
    training_time time NOT NULL DEFAULT '19:00',
    time_zone varchar(64) NOT NULL DEFAULT 'UTC',
    updated_at timestamptz NOT NULL DEFAULT now()
);

-- Telefonos con su token de Expo Push. Un token es de un solo usuario (el ultimo que inicio sesion).
CREATE TABLE push_devices (
    token varchar(255) PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    platform varchar(20),
    created_at timestamptz NOT NULL DEFAULT now(),
    last_seen_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX idx_push_devices_user ON push_devices (user_id);

-- Un recordatorio por usuario y dia: la fila se crea antes de enviar, asi nunca sale dos veces.
CREATE TABLE reminder_log (
    user_id uuid NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    reminder_date date NOT NULL,
    routine_day_id uuid REFERENCES routine_days(id) ON DELETE SET NULL,
    with_tip boolean NOT NULL DEFAULT false,
    status varchar(20) NOT NULL DEFAULT 'SENDING' CHECK (status IN ('SENDING', 'SENT', 'FAILED')),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, reminder_date)
);

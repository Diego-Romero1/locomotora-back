-- En casa sin equipo las dominadas y los fondos se cambian por otros ejercicios: la descripcion no puede darlos por
-- hechos. Quien ve la version con barra y paralelas tiene el aviso aparte.
UPDATE routines
SET description = 'Fuerza con tu propio peso, a pocas repeticiones.'
WHERE template_key = 'CALI3' AND user_id IS NULL;

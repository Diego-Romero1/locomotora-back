# Músculos que cuenta cada ejercicio

`core_muscles.tsv` dice, para los 153 ejercicios habituales (`is_core`), qué músculo suma una serie completa y cuáles
suman media. Se revisó a mano: los músculos secundarios del catálogo de origen son demasiado amplios (cada sentadilla
sumaba a pantorrillas y cada remo a hombros).

Criterios:

- Un solo músculo principal por ejercicio; los que ayudan de verdad suman 1/2. Los que solo estabilizan no suman.
- Abductores (glúteo medio) cuenta como Glúteos.
- No cambia `primary_muscle_group`: ese dato sigue ordenando el catálogo. Peso muerto rumano aparece en Espalda, pero
  sus series cuentan para Isquiotibiales.

El resto del catálogo usa la regla por músculo escrita en la migración. Para corregir un ejercicio que ya se
publicó, no se edita V30: se crea una migración nueva.

`python3 build_muscles.py` genera `V30__exercise_muscle_shares.sql` a partir del TSV.

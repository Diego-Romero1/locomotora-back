"""Genera V31__routine_templates.sql a partir de templates.txt."""

import re
from pathlib import Path

HERE = Path(__file__).parent
TARGET = HERE.parents[1] / "src/main/resources/db/migration/V31__routine_templates.sql"
OBJECTIVES = {"BUILD_MUSCLE", "IMPROVE_STRENGTH", "LOSE_WEIGHT", "GENERAL_FITNESS", "IMPROVE_ENDURANCE"}
LEVELS = {"BEGINNER", "INTERMEDIATE", "ADVANCED"}
SPLITS = {"FULL_BODY", "UPPER_LOWER", "ARNOLD_SPLIT"}
PLACES = {"FULL_GYM", "BASIC_GYM", "HOME_EQUIPPED", "HOME_NONE", "HOME_KETTLEBELL"}


def quote(value) -> str:
    return "NULL" if value is None else "'" + value.replace("'", "''") + "'"


def read():
    templates, seen = [], set()
    for line in (HERE / "templates.txt").read_text(encoding="utf-8").splitlines():
        text = line.strip()
        if not text or text.startswith("#"):
            continue
        if not line.startswith(" "):
            key, title, objective, level, split, place, focus, rests = [part.strip() for part in line.split("|")]
            assert key not in seen, key
            assert objective in OBJECTIVES and level in LEVELS and split in SPLITS and place in PLACES, key
            assert focus in {"-", "GLUTES"}, key
            seen.add(key)
            compound, isolation = map(int, rests.split(","))
            templates.append({"key": key, "title": title, "objective": objective, "level": level, "split": split,
                              "place": place, "focus": None if focus == "-" else focus, "compound": compound,
                              "isolation": isolation, "description": None, "days": []})
        elif text.startswith(">"):
            templates[-1]["description"] = text[1:].strip()
        elif not text.startswith("~"):
            title, exercises = text.split(": ", 1)
            items = []
            for item in exercises.split("; "):
                name, sets, low, high = re.fullmatch(r"(.+) (\d+)x(\d+)-(\d+)", item).groups()
                assert int(low) <= int(high) and name not in {i[0] for i in items}, (templates[-1]["key"], item)
                items.append((name, int(sets), int(low), int(high)))
            templates[-1]["days"].append((title, items))
    return templates


templates = read()
comma = ",\n"
header_rows = comma.join(
    f"    ({quote(t['key'])}, {quote(t['title'])}, {quote(t['description'])}, {quote(t['objective'])}, {quote(t['level'])}, "
    f"{quote(t['split'])}, {quote(t['place'])}, {quote(t['focus'])}, {len(t['days'])}, {t['compound']}, {t['isolation']})"
    for t in templates)
day_rows = comma.join(
    f"    ({quote(t['key'])}, {index}, {quote(title)})"
    for t in templates for index, (title, _) in enumerate(t["days"], 1))
exercise_rows = comma.join(
    f"    ({quote(t['key'])}, {day}, {position}, {quote(name)}, {sets}, {low}, {high})"
    for t in templates for day, (_, items) in enumerate(t["days"], 1)
    for position, (name, sets, low, high) in enumerate(items, 1))

sql = (HERE / "V31.template.sql").read_text(encoding="utf-8")
for mark, rows in (("--HEADERS--", header_rows), ("--DAYS--", day_rows), ("--EXERCISES--", exercise_rows)):
    assert sql.count(mark) == 1, mark
    sql = sql.replace(mark, rows)
TARGET.write_text(sql, encoding="utf-8")
print(len(templates), "plantillas,", sum(len(t["days"]) for t in templates), "días")

"""Валидатор и компаратор отчётов бенчмарка рендера.

## Зачем отдельный инструмент

У рендера три клиента и будет четвёртый. Сравнивать их отчёты глазами
бесполезно: цифры выглядят одинаково, а сняты на разных сценах, с разными
сидами и разным качеством. Правило простое: **отчёт без полных метаданных
не участвует в сравнении**, а расхождение метаданных — это ошибка, а не
предупреждение.

## Почему null, а не ноль

Ноль неотличим от честного измерения. Если клиент не умеет GPU-таймеры,
поле `gpuP95Ms` остаётся `null`, и медиана «0.0 мс» никогда не появится
в сравнении как настоящий результат.

## Что считается несравнимым

Сцена, сид, хеш качества, разрешение, клиент, режим present и хеш манифеста
ассетов. Разные GPU сравнимы: смысл сравнения — в разнице железа.
"""

from __future__ import annotations

import json
import math
from dataclasses import dataclass
from pathlib import Path
from typing import Any, Iterable, Sequence

SCHEMA_PATH = Path(__file__).resolve().parent.parent / "render-config" / "benchmark-report-v1.json"

# Схема объявляет additionalProperties: false. Без этой проверки клиент
# дописывал в отчёт удобные ему поля (`ships`, `bodies`), схема молча
# расходилась с реальностью, а компаратор их просто игнорировал.
ALLOWED_FIELDS = frozenset(
    json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))["properties"],
)

REQUIRED_FIELDS = (
    "renderBenchmarkVersion",
    "client",
    "scene",
    "seed",
    "commit",
    "os",
    "gpu",
    "runtime",
    "vsync",
    "presentMode",
    "warmupMs",
    "durationMs",
    "frames",
    "stopReason",
    "frameP50Ms",
    "frameP95Ms",
    "frameP99Ms",
    "renderedAverageFps",
    "presentedAverageFps",
    "limitations",
)

COMPARABLE_FIELDS = (
    "scene",
    "seed",
    "commit",
    "client",
    "runtime",
    "resolvedQualityHash",
    "renderWidth",
    "renderHeight",
    "vsync",
    "presentMode",
    "assetManifestHash",
)

ORDERED_TIMINGS = ("frameP50Ms", "frameP95Ms", "frameP99Ms")

SUPPORTED_VERSION = 1


class BenchmarkError(ValueError):
    """Отчёт не соответствует контракту."""


def load_report(path: str | Path) -> dict[str, Any]:
    data = json.loads(Path(path).read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise BenchmarkError(f"{path}: отчёт должен быть объектом JSON")
    return data


def validate_report(report: dict[str, Any]) -> dict[str, Any]:
    """Проверить отчёт по контракту.

    Возвращает тот же отчёт для цепочек. Бросает [BenchmarkError] с перечнем
    всех проблем сразу, чтобы не чинить их по одной.
    """
    problems: list[str] = []

    missing = [field for field in REQUIRED_FIELDS if field not in report]
    if missing:
        problems.append("нет обязательных полей: " + ", ".join(missing))

    unknown = sorted(set(report) - ALLOWED_FIELDS)
    if unknown:
        problems.append("поля вне схемы: " + ", ".join(unknown))

    if report.get("renderBenchmarkVersion") != SUPPORTED_VERSION:
        problems.append(
            f"renderBenchmarkVersion={report.get('renderBenchmarkVersion')!r}, "
            f"ожидался {SUPPORTED_VERSION}",
        )

    for field in ("durationMs", "warmupMs", "frames"):
        value = report.get(field)
        if isinstance(value, bool) or not isinstance(value, int):
            problems.append(f"{field} должен быть целым числом, получено {value!r}")
        elif value < 0:
            problems.append(f"{field} не может быть отрицательным: {value}")

    if isinstance(report.get("durationMs"), int) and report["durationMs"] <= 0:
        problems.append("durationMs должен быть больше нуля")
    if isinstance(report.get("frames"), int) and report["frames"] == 0:
        problems.append("frames=0: отчёт без единого кадра в статистике бесполезен")

    for field in ORDERED_TIMINGS:
        value = report.get(field)
        if value is not None and not _is_finite_number(value):
            problems.append(f"{field} должен быть числом или null, получено {value!r}")

    p50, p95, p99 = (report.get(f) for f in ORDERED_TIMINGS)
    if None not in (p50, p95, p99):
        if not (p50 <= p95 <= p99):
            problems.append(f"перцентили не упорядочены: p50={p50}, p95={p95}, p99={p99}")

    for field in ("renderedAverageFps", "presentedAverageFps", "onePercentLowFps", "gpuP95Ms"):
        value = report.get(field)
        if value is not None and not _is_finite_number(value):
            problems.append(f"{field} должен быть числом или null, получено {value!r}")
        elif isinstance(value, (int, float)) and value < 0:
            problems.append(f"{field} не может быть отрицательным: {value}")

    limitations = report.get("limitations")
    if not isinstance(limitations, list):
        problems.append("limitations должен быть массивом строк")
    else:
        for entry in limitations:
            if not isinstance(entry, str) or not entry.strip():
                problems.append(f"limitations: пустая или нестроковая запись {entry!r}")

    # Инвариант конвейера: что вошло, то либо видно, либо отсечено.
    visible, culled = report.get("visibleInstances"), report.get("culledInstances")
    entered = report.get("submittedPlusCulled")
    if None not in (visible, culled, entered) and visible + culled != entered:
        problems.append(
            f"visible+culled={visible + culled} не равно входу {entered}: "
            "часть объектов потерялась в конвейере",
        )

    if problems:
        joined = "\n  - ".join(problems)
        raise BenchmarkError(f"отчёт не прошёл проверку:\n  - {joined}")
    return report


def compare_reports(reference: dict[str, Any], candidate: dict[str, Any],
                    allow_metadata_mismatch: bool = False) -> dict[str, Any]:
    """Сравнить два отчёта.

    Метаданные должны совпадать, иначе сравнение бессмысленно: разные сцены
    или качество дают разные числа, которые ничего не говорят о клиенте.
    Диагностический флаг [allow_metadata_mismatch] снимает проверку явно
    и записывает расхождения в результат.
    """
    validate_report(reference)
    validate_report(candidate)

    mismatches = [
        field for field in COMPARABLE_FIELDS
        if reference.get(field) != candidate.get(field)
    ]
    if mismatches and not allow_metadata_mismatch:
        details = "\n  - ".join(
            f"{field}: {reference.get(field)!r} != {candidate.get(field)!r}"
            for field in mismatches
        )
        raise BenchmarkError(
            "отчёты несравнимы, различаются метаданные:\n  - " + details,
        )

    deltas: dict[str, Any] = {}
    for field in ("frameP50Ms", "frameP95Ms", "frameP99Ms",
                  "renderedAverageFps", "presentedAverageFps", "onePercentLowFps",
                  "gpuP50Ms", "gpuP95Ms"):
        base, candidate_value = reference.get(field), candidate.get(field)
        if base is None or candidate_value is None:
            deltas[field] = None
            continue
        deltas[field] = {
            "reference": base,
            "candidate": candidate_value,
            "absolute": candidate_value - base,
            "relative": (candidate_value - base) / base if base else None,
        }

    return {
        "comparable": not mismatches,
        "metadataMismatches": mismatches,
        "deltas": deltas,
        "candidateLimitations": candidate.get("limitations", []),
    }


def percentile(values: Iterable[float], fraction: float) -> float:
    """Перцентиль по ближайшему рангу.

    Тот же метод, что в `FrameBenchmark.p95` на Kotlin-стороне: если два
    клиента считают перцентиль по-разному, их числа несравнимы, и виноват
    будет тот, кто считает, а не тот, кто медленнее.
    """
    ordered: Sequence[float] = sorted(values)
    if not ordered:
        raise BenchmarkError("перцентиль пустого набора не определён")
    if not 0 < fraction <= 1:
        raise BenchmarkError(f"доля перцентиля должна быть в (0, 1], получено {fraction}")
    index = math.ceil(len(ordered) * fraction) - 1
    return ordered[max(index, 0)]


def _is_finite_number(value: Any) -> bool:
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)

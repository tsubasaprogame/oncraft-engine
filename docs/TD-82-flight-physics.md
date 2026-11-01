# TD-82 — Исследование физики полёта

> **Статус (ревизия 2026-10-18):** ЗАКРЫТ — `autopilotTick` + `leadPositionFloat` (38 вхождений); орбиты вокруг цели больше не наблюдаются.

## Problem

Реактивное руление автопилота не доводит корабль к цели при углах больше 45°. Попытка явной state machine также не решила проблему. Наблюдается орбита вокруг цели.

## Symptoms

- Z-образная траектория при заходе на цель;
- бесконечная орбита вокруг цели;
- орбита вокруг waypoint.

Круги в UI подтверждены как preview боевых waypoint, а не как визуальный баг.

## Seven attempted iterations

1. widened deadzone;
2. angular braking;
3. near+stopped fallback;
4. safeSpeed deadzone;
5. source-tag diagnostics;
6. arrival/braking refinements;
7. CRUISE/BRAKE/TURN state machine.

## What failed and hypotheses

Ни один из семи вариантов не устранил реактивную орбиту устойчиво. Текущие гипотезы: максимальный поворот `PI/48` (3.75°/tick), скорость 1.2 и малая deadzone создают недостаточную возможность погасить боковую составляющую до пролёта цели.

## Future ideas

- **A:** zero-start acceleration/braking;
- **B:** side dead zones;
- **C:** turn rate 15–20°;
- **D:** predictive planning на 5–10 ticks.

## Scope

Это отдельный TD. Он не блокирует TD-80 или TD-79c. Перед изменением `maxTurnRate` необходимо подтвердить, что baseline после rollback действительно плох.

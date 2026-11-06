# Remove Unused Star Catalog Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Удалить неподключённую цепочку Hipparcos и её лицензии, не меняя текущий игровой фон.

**Architecture:** Production-рендер продолжает использовать только `SkyDomeRenderer`. Отдельные неиспользуемые `StarCatalog` → `StarfieldRenderer` → `StarCoordinates`, их данные, конвертер, шейдеры и тесты удаляются целиком.

**Tech Stack:** Kotlin, LWJGL/OpenGL 3.3, Python standard library, Gradle.

## Global Constraints

- Работать только в текущей копии `oncraft` внутри рабочей папки.
- Не менять `SkyDomeRenderer`, панораму, туманности и настройки фона.
- Не удалять лицензии используемых ресурсов Земли, облаков, панорамы и шрифтов.
- Не перезаписывать unrelated пользовательские изменения.
- Не использовать подагентов.
- Commit и push не выполнять без отдельной просьбы пользователя.

---

### Task 1: Удалить мёртвую цепочку каталога

**Files:**
- Delete: `tools/input/hip_main.dat`
- Delete: `tools/input/hipparcos-ReadMe.txt`
- Delete: `tools/star_catalog.py`
- Delete: `tools/test_star_catalog.py`
- Delete: `tools/__pycache__/star_catalog.cpython-312.pyc`
- Delete: `tools/__pycache__/test_star_catalog.cpython-312.pyc`
- Delete: `render-lwjgl/src/main/resources/render/stars.csv`
- Delete: `render-lwjgl/src/main/resources/render/star-catalog-license.md`
- Delete: `render-lwjgl/src/main/resources/render/star.vert`
- Delete: `render-lwjgl/src/main/resources/render/star.frag`
- Delete: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCatalog.kt`
- Delete: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarfieldRenderer.kt`
- Delete: `render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCoordinates.kt`
- Delete: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCatalogTest.kt`
- Delete: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarfieldRendererTest.kt`
- Delete: `render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCoordinatesTest.kt`
- Modify: `docs/render-earth-import.md`

**Interfaces:**
- Consumes: существующий production `SkyDomeRenderer` и `RenderOptions.starfield`.
- Produces: отсутствие классов, ресурсов и конвертера Hipparcos; публичные интерфейсы игры и snapshot не меняются.

- [ ] **Step 1: Зафиксировать текущие production-связи**

Run: поиск `StarfieldRenderer(`, `StarCatalog.load` и `stars.csv` в `render-lwjgl/src/main`.
Expected: упоминания только внутри удаляемой цепочки и её лицензии; production `GlRenderer` использует `SkyDomeRenderer`.

- [ ] **Step 2: Удалить перечисленные файлы**

Run:

```bash
rm -f tools/input/hip_main.dat tools/input/hipparcos-ReadMe.txt \
  tools/star_catalog.py tools/test_star_catalog.py \
  tools/__pycache__/star_catalog.cpython-312.pyc \
  tools/__pycache__/test_star_catalog.cpython-312.pyc \
  render-lwjgl/src/main/resources/render/stars.csv \
  render-lwjgl/src/main/resources/render/star-catalog-license.md \
  render-lwjgl/src/main/resources/render/star.vert \
  render-lwjgl/src/main/resources/render/star.frag \
  render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCatalog.kt \
  render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarfieldRenderer.kt \
  render-lwjgl/src/main/kotlin/org/oncraft/render/lwjgl/StarCoordinates.kt \
  render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCatalogTest.kt \
  render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarfieldRendererTest.kt \
  render-lwjgl/src/test/kotlin/org/oncraft/render/lwjgl/StarCoordinatesTest.kt
```

Expected: команда завершается с кодом 0; другие ресурсы остаются на месте.

- [ ] **Step 3: Убрать устаревшую команду из документации**

Удалить из `docs/render-earth-import.md` строку:

```bash
python -m unittest discover -s tools -p test_star_catalog.py -v
```

Expected: команды `test_import_glb.py`, `test_verify_earth_import.py` и `:render-lwjgl:check` остаются.

- [ ] **Step 4: Проверить отсутствие ссылок**

Run: поиск `StarCatalog|StarfieldRenderer|StarCoordinates|star_catalog|star-catalog|stars.csv|hip_main` в исходниках, ресурсах, tools и актуальной документации.
Expected: совпадения только в исторических spec/plan документах удаления либо отсутствуют; production-ссылок нет.

- [ ] **Step 5: Запустить автоматические проверки**

Run:

```bash
python -m unittest discover -s tools -p test_import_glb.py -v
python -m unittest discover -s tools -p test_verify_earth_import.py -v
./gradlew.bat :render-lwjgl:check
```

Expected: 6 + 6 Python-тестов PASS; Gradle `BUILD SUCCESSFUL`; JaCoCo LINE ≥80 % и BRANCH ≥75 %.

- [ ] **Step 6: Проверить нативный игровой кадр**

Run:

```bash
python tools/verify_earth_import.py --quality balanced --with-game
```

Expected: `verification.json` содержит `status=passed`, четыре результата имеют `glError=0`; `game.png` сохраняет прежнюю панораму и туманности без регрессии.

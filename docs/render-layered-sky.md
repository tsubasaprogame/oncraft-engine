# LAYERED: RGB + depth-небо

`LAYERED` — экспериментальный opt-in режим фона. Он дополняет существующие режимы, не заменяя их:

- `PROCEDURAL` — текущий шейдерный вариант без внешней панорамы;
- `TEXTURE` — минимальная графика с исходной панорамой;
- `LAYERED` — бесшовная RGB-панорама, карта глубины, стабильные звёзды и галактика.

Это первый одиночный RGB+depth-прототип, а не финальная многослойная композиция.

## Ресурсы

Оригинальные ресурсы генерируются локально без нейросети и стороннего кода:

```bash
python tools/skyforge.py --output render-lwjgl/src/main/resources/render/layered --width 2048 --height 1024 --seed 1337
```

Генератор создаёт:

- `layered-color.png` — 8-bit RGB equirectangular-панораму;
- `layered-depth.png` — 8-bit grayscale карту относительной глубины;
- `manifest.json` — размеры, seed и SHA-256 обоих PNG.

Те же три файла без изменений находятся в `render-dx12/assets/render/layered/`. Звёзды в панораму не запекаются. Python, NumPy и Pillow нужны только для повторной генерации, а не для запуска игры.

## Запуск

DX12:

```bash
render-dx12/build/Debug/oncraft-render-dx12.exe --demo-scene sky --sky-mode layered --no-audio
```

OpenGL принимает системное свойство `oncraft.render.skyMode=layered`. Обычное значение по умолчанию остаётся `procedural`.

Профиль `sky-profile.json` управляет палитрой звёзд и галактики, интенсивностью, `parallaxStrength` и `animationSpeed`. Нулевой `parallaxStrength` отключает смещение по карте глубины; нулевой `animationSpeed` останавливает дрейф. Вращение камеры без изменения её положения не создаёт depth-параллакс.

## Проверка

```bash
python -m unittest tools.test_skyforge -v
./gradlew.bat :render-lwjgl:test --tests "org.oncraft.render.lwjgl.RenderOptionsTest" --tests "org.oncraft.render.lwjgl.SkyDomeRendererTest" --console=plain
python render-dx12/tests/render_smoke.py
python render-dx12/tests/sky_visual_compare.py --mode layered --label layered-first
```

Последняя команда записывает отдельные кадры OpenGL/DX12, общее сравнение и JSON с RGB-метриками в `render-dx12/build/`. Любая визуальная приёмка выполняется по этим живым кадрам, а не только по успешной компиляции.

Следующий этап после визуального одобрения — разделить дальнюю дымку, основную эмиссию, пыль и ближние волокна на независимые слои с собственными скоростями и глубиной.

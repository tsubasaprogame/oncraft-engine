# LAYERED: пространственное многослойное небо

`LAYERED` — основной режим фона с четырьмя независимыми слоями туманности, пространственными звёздами и отдельной галактикой. Доступны два режима:

- `LAYERED` — пять текстур, независимые глубина/движение слоёв, звёзды внутри эмиссии туманности и галактика с прозрачным краем;
- `TEXTURE` — минимальная графика с исходной панорамой.

Прежний режим `PROCEDURAL`, его отдельный DX12 pipeline, функции `proceduralNebula(...)`, `starLayer(...)`, `spiralGalaxy(...)` и старые секции профиля `nebulaLayers`, `starLayers`, `galaxy` удалены. Неизвестные поля старых профилей игнорируются загрузчиком; значение режима `procedural` отклоняется.

## Ресурсы и генерация

Оригинальные ресурсы генерируются локально без нейросети и стороннего шейдерного кода:

```bash
python tools/skyforge.py --output render-lwjgl/src/main/resources/render/layered --width 2048 --height 1024 --seed 1337 --galaxy-size 1024
```

Затем все PNG и `manifest.json` копируются без изменений в `render-dx12/assets/render/layered/`.

Runtime загружает пять обязательных ресурсов в фиксированные texture units / SRV slots:

| Unit / slot | Файл | Назначение | Смешивание по умолчанию |
|---|---|---|---|
| `0 / t0` | `far-haze.png` | дальняя дымка | alpha |
| `1 / t1` | `main-emission.png` | основная эмиссия и распределение звёзд | additive |
| `2 / t2` | `dust.png` | пыль | alpha |
| `3 / t3` | `near-filaments.png` | ближние волокна | additive |
| `4 / t4` | `galaxy.png` | отдельная RGBA-галактика | additive |

Все четыре панорамы имеют размер `2048 × 1024`, галактика — `1024 × 1024`. PNG содержат straight alpha; premultiply выполняется в шейдере. Галактика обязательна, только если её объект включён. Отсутствие обязательного ресурса выводит диагностику и отключает неполный кадр, без скрытой подмены.

`layered-color.png` и `layered-depth.png` сохранены как артефакты первого прототипа только для сравнения; текущий runtime их не использует. `manifest.json` содержит размеры, seed и SHA-256 всех семи PNG.

Python, NumPy и Pillow нужны только для повторной генерации, не для запуска игры.

## Настройка `layeredSky`

Оба `render/sky-profile.json` содержат одинаковую секцию `layeredSky` и общие настройки анимации, параллакса и цвета звёзд.

Для каждого из четырёх элементов `layers` задаются:

- `enabled`, `depth`, `opacity`;
- `rotationDegreesPerSecond` и трёхкомпонентный `driftPerSecond`;
- `blend`: `alpha` или `additive`.

Для трёх элементов `stars` задаются `density`, `size`, `brightness`, `depth`, собственные вращение/дрейф и `seedOffset`. Звёзды используют мировое направление и смещение позиции камеры, делённое на глубину; углы камеры и `viewForward` не смещают их пространственную решётку. `fwidth` и energy preservation уменьшают мерцание. Плотность возрастает вместе с alpha основной эмиссии.

У `galaxy` настраиваются unit-вектор `center`, `depth`, `angularSizeDegrees`, `tiltDegrees`, `rollDegrees`, `opacity`, вращение и дрейф.

Порядок вычисляется от дальнего к ближнему по уникальным глубинам включённых объектов:

| ID | Объект | Глубина по умолчанию |
|---|---|---|
| `0` | галактика | `24` |
| `1…3` | дальние / средние / ближние звёзды | `20 / 9 / 3` |
| `4…7` | дымка / эмиссия / пыль / волокна | `12 / 7 / 4 / 2` |

Порядок по умолчанию: `[0, 1, 4, 2, 5, 6, 3, 7]`. Одинаковые глубины включённых объектов, нечисловые значения, неизвестный blend и ненормированный центр галактики отклоняются с ошибкой `layeredSky`.

`animationSpeed = 0` останавливает внутреннее движение всех объектов. `parallaxStrength = 0` полностью отключает смещение от перемещения камеры. Вращение камеры на месте продолжает обычным образом менять видимое направление.

## Запуск

DX12:

```bash
render-dx12/build/Debug/oncraft-render-dx12.exe --demo-scene sky --sky-mode layered --no-audio
```

OpenGL принимает системное свойство `oncraft.render.skyMode=layered` или `texture`. В OpenGL и DX12 значение по умолчанию — `layered`.

## Проверка

```bash
python -m unittest tools.test_skyforge -v
./gradlew.bat check --console=plain
ctest --test-dir render-dx12/build -C Debug --output-on-failure
python render-dx12/tests/render_smoke.py
python render-dx12/tests/star_motion_stability.py
python render-dx12/tests/layered_motion_invariants.py
python render-dx12/tests/sky_visual_compare.py --mode layered --label layered-spatial
```

Последняя команда записывает кадры OpenGL/DX12 `1280 × 720`, общее сравнение и JSON с RGB-метриками в `render-dx12/build/`. Проверка движения создаёт девять кадров с малыми изменениями yaw. Проверка инвариантов отдельно подтверждает побайтовую неподвижность при нулевой анимации/параллаксе и большее смещение ближних волокон относительно дальней дымки. Визуальная приёмка выполняется по реальным кадрам, а не только по успешной компиляции.

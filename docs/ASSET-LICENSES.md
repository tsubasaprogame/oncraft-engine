# Происхождение и лицензии ресурсов

Этот документ фиксирует сведения о ресурсах нативного рендера и не задаёт общую лицензию OnCraft. Полные тексты лицензий хранятся рядом с соответствующими ресурсами.

## Земля `models/habitable`

### Исходная модель и дневная текстура

`manifest.json`, `geometry.bin` и `basecolor-0.png` получены из GLB-модели, ранее предоставленной пользователем как `earth-assets/earth.glb`. Рабочая копия для конвертации: `earth-cloud-lab/public/models/earth.glb`.

SHA-256 исходного GLB: `c92dd811b773258ab085255796498b882c773e1e704e0d2631e8eab568f2b59b`.

Отдельная лицензия на исходную модель в предоставленных материалах не указана. Конвертация, центрирование и масштабирование не добавляют прав на неё и не переводят её под MIT. Перед внешним распространением необходимо подтвердить права на исходную модель или заменить её ресурсом с известной лицензией.

### Ночная карта

`night.png` — независимая скалярная карта, созданная детерминированным генератором из собственного списка городских кластеров. NASA Black Marble и сторонние ночные текстуры не использовались.

Ночная карта и её производные распространяются под MIT; полный текст: `render-lwjgl/src/main/resources/models/habitable/LICENSE-generated-MIT.txt`.

### Объёмные облака

Портировано облачное ядро **Procedural Terrains**, автор ZyFou:

- исходный проект: https://github.com/ZyFou/ProceduralTerrains;
- зафиксированная ревизия: `8349b2c8c8637f355bfe17e01c76807d41994407`;
- лицензия: MIT;
- полный текст: `render-lwjgl/src/main/resources/models/habitable/LICENSE-terrains-MIT.txt`.

Перенесены и адаптированы генераторы 3D-шума, cubemap weather keyframes, сферический raymarch, scattering, powder, silver lining и low-resolution composite. Адаптация находится в `CloudNoiseVolumes.kt`, `CubeWeatherField.kt`, `WeatherKeyframes.kt`, `VolumetricCloudRenderer.kt` и шейдерах `cloud*`. Генератор ландшафта, React-редактор, Blender/Unity-плагины и atmosphere исходного проекта не входят в OnCraft.

Вариант Planetary GLSL из лаборатории сравнения в OnCraft не переносился; его лицензия здесь не требуется.

## Текущий фон космоса

### Туманности

`nebula-cyan.png` и `nebula-violet.png` созданы генератором изображений специально для этого проекта по плану `docs/superpowers/plans/2026-11-05-rotating-nebulae.md`. Внешние исходные изображения и сторонние уведомления для них не задокументированы.

### Панорама

`space-panorama.png` создана ассистентом в рамках работы над этим проектом для пользователя. Пользователь подтвердил, что панорама принадлежит ему. SHA-256 текущего ресурса: `df444797cd16b41d8aeb97cc086e66e774d2aad698a40c9a1ac565097fa2d946`.

Сторонняя атрибуция для панорамы не требуется; отдельная внешняя лицензия не заявляется. Упоминание ESO/S. Brunier относится только к старому нереализованному плану и не имеет отношения к фактическому PNG.

## Шрифты

`Canada1500-Regular.ttf` и `Canada1500-Bold.ttf` распространяются под CC0 (public domain) и используются в LWJGL и веб-интерфейсе. Отдельный лицензионный файл не требуется.

Копия `Canada1500-Regular.ttf` для Rust-клиента лежит в `render-client-rs/assets/fonts/` — тот же файл под той же лицензией.

### Inter (Rust-клиент)

Rust-клиент использует `Inter-Medium.ttf` (эталон B8, вес 500); `Inter-Regular.ttf` оставлен для сравнения.

- источник: https://github.com/rsms/inter, релиз `v4.1`, файл `Inter-4.1.zip`;
- SHA-256 архива: `9883fdd4a49d4fb66bd8177ba6625ef9a64aa45899767dde3d36aa425756b11e`;
- SHA-256 `Inter-Regular.ttf`: `40d692fce188e4471e2b3cba937be967878f631ad3ebbbdcd587687c7ebe0c82`;
- SHA-256 `Inter-Medium.ttf`: `97ad806f526e41546d46365bb3a393145f75b7b1568913db74549ad8b8dba872`;
- лицензия: SIL Open Font License 1.1, полный текст — `render-client-rs/assets/fonts/Inter-LICENSE.txt`;
- проверка: Windows Defender CustomScan архива и извлечённых TTF, угроз не найдено (2026-12-06).

Шрифты Noto и их `OFL.txt` в дистрибутив не входят.

## Городской фон станции

`render-client-rs/assets/backgrounds/b8-city.png` — производная от `ui-web/prototypes/assets/b8-city-isometric.jpg` (2048×1152): приведена к 1600×900 RGBA8 для загрузчика PNG в Rust-клиенте.

SHA-256 PNG: `029f990a80248098b99718491e4b75f74a93ce78bfa5749bb6e803e34098e025`.

Права на исходный JPEG в репозитории не задокументированы. Это ассет проекта из макета B8; перед внешним распространением необходимо подтвердить права или заменить его ресурсом с известной лицензией, как и для модели Земли.

## Гоночные ассеты `race-assets`

Пакет `race-assets/cars/derby_banger/` — оригинальные процедурные ресурсы, созданные скриптом `tools/blender/build_derby_banger.py` в Blender 5.x без сторонних моделей, текстур и звуков (в том числе без ассетов FlatOut 2). Скрипт генерирует `wheel.glb`, пять чистых раскрасок `body_<id>.glb`, пять повреждённых вариантов `body_<id>_damaged.glb`, `truck_manifest.json` и `derby_banger.race-car.json`; `.blend` в репозиторий не входит. Ресурсы распространяются под CC0-1.0. OCPK-копии в `cooked/` получаются локально через `tools/blender/cook_race_assets.py` и в git не хранятся.

Пакет `race-assets/cars/vandal_coupe/` — оригинальные процедурные ресурсы, созданные скриптами `tools/baku/vandal_coupe/` через Baku (Blender 5.x, bpy-style JavaScript) без сторонних моделей, изображений, текстур и звуков; FlatOut 2 использовалась только как общий референс уровня качества, его файлы не распаковывались и не конвертировались. Скрипты генерируют `wheel.glb`, четыре чистых раскраски `body_<id>.glb`, четыре повреждённых варианта `body_<id>_damaged.glb`, `truck_manifest.json` и `vandal_coupe.race-car.json`; материалы процедурные, без текстур. Ресурсы распространяются под CC0-1.0. OCPK-копии в `cooked/` получаются локально через `python tools/blender/cook_race_assets.py --car-dir race-assets/cars/vandal_coupe` и в git не хранятся.

Пакет `race-assets/cars/scorpione_rs/` — оригинальные процедурные ресурсы, созданные скриптами `tools/baku/scorpione_rs/` через Baku без сторонних моделей, изображений, текстур, логотипов и звуков (Lancia 037 использовалась только как общий силуэтный ориентир, её ассеты и названия не копировались). Скрипты генерируют `wheel.glb`, четыре чистых раскраски `body_<id>.glb`, четыре повреждённых варианта `body_<id>_damaged.glb`, `truck_manifest.json`, `scorpione_rs.race-car.json` и таблицу сменных точек крепления `body_mounts.json`; материалы процедурные, без текстур. Ресурсы распространяются под CC0-1.0. OCPK-копии в `cooked/` получаются локально через `python tools/blender/cook_race_assets.py --car-dir race-assets/cars/scorpione_rs` и в git не хранятся.

Пакет `race-assets/cars/ridgeback_r7/` — оригинальные ресурсы, созданные в Spline для OnCraft (кузов, колесо, манифест и `ridgeback_r7.race-car.json`), распространяются под Apache-2.0. Пакеты `race-assets/cars/shelby_gt500/`, `race-assets/cars/ferrari_futuro/`, `race-assets/cars/countach_matte_red/` и `race-assets/cars/mclaren_720s_spider/` — переработанные для OnCraft геометрия и текстуры из публичной сцены Spline «Luxury Car Asset Pack 1» (https://my.spline.design/luxurycarassetpack1-IZRzffB8tFm0OMa4FPtNRrW4/): модели перемасштабированы и развёрнуты в модельный фрейм OnCraft, колёса вырезаны из исходной геометрии в отдельные GLB, добавлены манифест колёс и JSON-спецификация. Автор и точные условия лицензии в сцене не указаны; до подтверждения условий распространения (например, Community-сцена Spline CC BY 4.0 с обязательной атрибуцией или коммерческая лицензия Spline) эти пакеты не считать CC0/Apache-2.0 и не включать в релизы и дистрибутивы.

# GPU-driven рендер OnCraft: culling, indirect, LOD и большие координаты

Дата: 2026-11-08. Ветка: `dx12-render-client`.

## 1. Цель

Построить GPU-driven pipeline для OpenGL и DirectX 12, сохранив текущий рендер как рабочий fallback. Основная цель — максимальный устойчивый FPS на RX 9070 XT без исчезновения объектов, LOD-мигания, рассинхронизации UI и потери точности на больших координатах.

Обязательные возможности:

- GPU frustum culling и настраиваемая дальность по классам объектов;
- двухфазный conservative Hi-Z occlusion culling;
- GPU LOD selection, meshlet culling для тяжёлых моделей и дальние impostor-билборды;
- instancing, объединённая геометрия, indirect draw и минимум CPU-переключений;
- переиспользуемые пулы объектов и буферов без ежекадровых аллокаций в установившемся режиме;
- floating origin и reversed-Z;
- 12 панорам неба через texture array с независимой глубиной, вращением и drift;
- честные стресс-тесты с CPU/GPU-метриками и сравнением со старым pipeline.

## 2. Текущее состояние и ограничения

На момент проектирования:

- корабли уже используют instancing, но OpenGL рисует обычные и импортированные тела по одному;
- DX12 имеет два instance buffer по 4096 элементов и при переполнении может отбросить корабли;
- frustum/occlusion culling, LOD, impostor и floating origin отсутствуют;
- OpenGL создаёт упакованные массивы каждый кадр, DX12 создаёт списки `InstanceData` каждый кадр;
- статические mesh-буферы DX12 находятся в upload heap;
- DX12 ожидает завершения GPU после каждого `Present`, фактически блокируя параллельность CPU/GPU;
- камера использует far plane 2000 и обычный depth;
- небо жёстко ограничено четырьмя панорамами, тремя звёздными группами и одной галактикой;
- текущий OpenGL context 3.3 не поддерживает требуемый compute + SSBO + indirect контур.

Новый pipeline не должен менять игровую симуляцию, save format, сетевой `RenderSnapshot` или UI-контракт.

## 3. Выбранная архитектура

### 3.1 Два режима

`auto | gpu | legacy`:

- `gpu` требует GPU-driven возможности и явно сообщает, если они недоступны;
- `legacy` сохраняет текущий checked-in путь для сравнения и минимальной совместимости;
- `auto` выбирает GPU-driven при поддержке возможностей и достаточном объёме работы. Порог включается только после замера; до профилирования используется GPU-driven для stress-сцен и legacy для маленьких.

OpenGL GPU-driven требует core 4.6: compute shaders, SSBO, `glMultiDrawElementsIndirect`, `glDispatchComputeIndirect`, `gl_DrawID`, `glClipControl`. Текущий OpenGL 3.3 остаётся fallback.

DX12 использует compute + `ExecuteIndirect`. Mesh shaders включаются только после `CheckFeatureSupport`; их отсутствие не отключает обычный indexed indirect pipeline.

### 3.2 Основные компоненты

Логические границы одинаковы в обоих backend, реализации остаются нативными C++/Kotlin:

1. **ActiveSceneSet** — стабильные ID, free-list пулы и CPU broadphase активной области.
2. **RenderOrigin** — единственный перевод absolute double → camera-relative float.
3. **GpuSceneBuffers** — объектные записи, mesh/LOD/material tables и per-frame upload arenas.
4. **VisibilityPipeline** — early/late culling, Hi-Z и counters без синхронного readback.
5. **BatchLayout** — статические команды по mesh + material + LOD и compacted visible-instance buffers.
6. **GeometryPipeline** — indexed indirect для всех поддерживаемых моделей; meshlet/mesh shader path для DX12 Ultimate.
7. **ImpostorPipeline** — отдельный billboard batch и атлас.
8. **FrameArena** — двойная/тройная буферизация и ожидание только при повторном использовании slot.
9. **RenderProfiler** — отложенные timestamp/counter readbacks и JSON-отчёты.
10. **SkyArrayPipeline** — один fullscreen pass и texture array панорам.

Не создаётся общий новый доменный модуль и не дублируются игровые правила в рендере.

### 3.3 Точки расширения для будущих backend

Backend-neutral контракт описывает `RenderOrigin`, object/batch records, LOD/impostor metadata, visibility counters и logical frame graph. Он не содержит HLSL/GLSL, descriptor heap, SSBO, fence или OpenGL enum.

Каждый backend отдельно реализует capability detection, upload, visibility dispatch, indirect execution, синхронизацию и timestamp queries. Общий frame graph не требует обязательного compute:

- **DX11:** будущий CPU visibility + instancing fallback; indirect/compute path может быть добавлен отдельно без изменения object/batch records;
- **Vulkan:** полный compute + MDI + mesh shader path на том же logical frame graph;
- **WebGL:** ограниченный instanced/LOD path; отсутствие compute/Hi-Z/indirect не влияет на контракт сцены;
- **DX12/OpenGL:** реализации текущего проекта.

Новые backend не добавляются заглушками заранее. Сейчас создаются только интерфейсы и data layout, необходимые двумя рабочими реализациями.

## 4. Данные сцены и батчинг

### 4.1 Object record

Каждый кандидат содержит:

- stable ID и generation;
- absolute double-позицию на CPU и relative float-позицию на GPU;
- bounding sphere и, для meshlet path, ссылку на bounds/meshlet table;
- scale/rotation и флаги player/target/critical;
- mesh/material ID;
- поддерживаемые LOD и impostor;
- предыдущий LOD для гистерезиса;
- mesh/impostor draw distance.

CPU выполняет только broadphase и запись активных кандидатов. Точный frustum, distance, occlusion и LOD выполняются на GPU.

### 4.2 Команды по batch, не по объекту

Для каждого `mesh + material + LOD` заранее создаётся indirect command. Compute-culling добавляет ID видимых объектов в соответствующий compacted buffer и атомарно увеличивает `instanceCount` команды.

Vertex shader получает объект через `SV_InstanceID` / `gl_InstanceID` и visible-ID buffer. DX12 command signature записывает batch ID в root constant; OpenGL использует `gl_DrawID` и batch metadata SSBO.

Геометрия статических моделей объединяется в большие vertex/index buffers. Команда хранит `firstIndex/startIndex`, `baseVertex` и `startInstance`. Это позволяет один раз привязать общие буферы и выполнить MDI/`ExecuteIndirect` без draw call на каждый объект.

Материалы используют texture arrays/atlases. OpenGL bindless textures не являются обязательной зависимостью.

### 4.3 GPU buffers

- статические mesh/index/meshlet buffers: DX12 default heap, загрузка через staging один раз;
- динамические object/visible/command buffers: явные SRV/UAV или SSBO states и barriers;
- per-frame upload arenas: persistent mapping, выравнивание и geometric growth вне кадра;
- счётчики сбрасываются GPU clear/copy;
- late dispatch использует indirect count, поэтому CPU не читает число rejected objects;
- counters/timestamps читаются только после завершения соответствующего frame slot и только для диагностики/benchmark.

Переполнение не должно молча удалять корабли. Есть bounded capacity, счётчик overflow, диагностика и детерминированный приоритет critical → расстояние → stable ID. Debug-сборка включает bounds validation.

## 5. Frame graph

### 5.1 CPU

1. Дождаться fence только для переиспользуемого frame slot, а не после каждого кадра.
2. Обновить active set и floating origin.
3. Записать object records и camera/previous-camera constants в arena.
4. Подать команды без чтения GPU-результатов текущего кадра.

По умолчанию два frames in flight; третий допускается настройкой после измерения latency. `Present` не сопровождается немедленным полным `waitForGpu`. Полное ожидание остаётся при resize, shutdown и ресурсном переиспользовании.

### 5.2 GPU: opaque world

1. **Reset** — очистить counters, command instance counts и late-dispatch arguments.
2. **Early instance cull** — distance + frustum + LOD + previous-final Hi-Z; survivors попадают в early batches, occluded — в rejected list.
3. **Early meshlet cull** — для mesh-shader path отбросить frustum/cone/Hi-Z meshlets ранних survivors; сформировать indirect mesh dispatch.
4. **Early draw** — indexed MDI/`ExecuteIndirect` и/или indirect `DispatchMesh`.
5. **Build current Hi-Z** — depth mip 0 и conservative reduction полного текущего opaque depth.
6. **Late instance cull** — indirect dispatch только по rejected list, повторный тест уже против current Hi-Z; disoccluded survivors попадают в late batches.
7. **Late meshlet cull и draw** — аналогично early, без повторного distance/frustum теста.
8. **Impostors/transparent** — отдельные упорядоченные проходы; они не записывают opaque Hi-Z, если это нарушает conservative test.
9. **Sky, effects, overlays** — в существующем порядке относительно world depth; UI остаётся после мира.
10. **Timestamps** — завершить GPU-замеры; readback выполняется позже.

Camera cut, смена системы, resize и первый кадр отключают previous-frame occlusion. Двухфазная схема обязана восстанавливать вновь открывшиеся объекты в том же кадре, а не через один кадр.

Async compute не включается ради самого факта: сначала корректные barriers на direct queue. Независимая работа выносится асинхронно только после доказанного выигрыша профилем.

## 6. Conservative visibility

### 6.1 Frustum и дальность

Bounding sphere проверяется против шести плоскостей. Объект на границе считается видимым. Дальность отсчитывается от камеры до ближайшей точки bounds, чтобы большая планета не исчезала, пока её поверхность ещё видна.

Настройки раздельные:

- `shipMeshDistance`;
- `bodyMeshDistance`;
- `debrisDistance`;
- `impostorDistance`;
- `cameraFar`.

Малые объекты с субпиксельным размером могут отбрасываться small-feature culling с учётом яркости и critical flag.

### 6.2 Hi-Z

Hi-Z строится из opaque depth текущего кадра. Reduction учитывает reversed-Z и нечётные размеры mip через необходимые 2×2/3×3 samples; нельзя использовать обычную усреднённую mipmap.

По screen-space bounds выбирается mip, покрывающий объект целиком. Сравнение использует ближайшую depth объекта, conservative bias и farthest-depth pyramid. При любом сомнении объект рисуется.

Отдельно тестируются:

- объект полностью за планетой;
- частично выступающий объект;
- объект перед occluder;
- резкий поворот и disocclusion;
- camera cut и первый кадр;
- нечётное разрешение и изменение render scale.

## 7. LOD, meshlets и impostor

### 7.1 Object LOD

LOD выбирается по projected screen size, а не только по расстоянию. Гистерезис использует предыдущий LOD и отдельные входные/выходные пороги, исключая мигание на границе.

Каждый mesh описывает:

- LOD0 — исходная геометрия;
- один или несколько упрощённых LOD;
- impostor или отсутствие impostor;
- bounds и material compatibility.

Соотношения упрощения настраиваются asset profile; жёсткие значения не подменяют визуальную приёмку. LOD выбирается GPU до vertex processing.

### 7.2 Meshlets

Тяжёлая планета порядка 100 000 полигонов обрабатывается при импорте:

- vertex cache/overdraw optimization;
- simplification LOD;
- meshlet generation;
- bounds и normal-cone данные для frustum/cone culling.

Используется MIT-библиотека `meshoptimizer`; её copyright и licence добавляются в notices. Формат meshlet assets версионируется и валидируется.

DX12 mesh-shader path включается при поддержке драйвера. Compute/amplification отбрасывает невидимые meshlets, indirect dispatch обрабатывает только survivors. Если mesh shaders недоступны, используется object LOD + indexed indirect; это честный fallback, а не скрытая замена результата.

OpenGL 4.6 сохраняет indexed indirect path без обязательных vendor-specific mesh shader extensions.

### 7.3 Impostor

Дальний объект рисуется billboard из атласа с atlas frame, размером, цветом/освещением и stable orientation. Переход mesh → impostor имеет гистерезис. Impostor не должен менять picking и игровые координаты.

## 8. Floating origin и depth

Абсолютные игровые координаты остаются double в snapshot/domain. Для каждого кадра выбирается origin около игрока/камеры:

`relative = float(absoluteDouble - originDouble) / WORLD_SCALE`.

Одинаковый origin используют world meshes, clouds, combat/location effects, picking, overlays и capture. Нельзя переносить только планеты или только камеру.

Проекции переводятся на reversed-Z:

- DX12: zero-to-one clip, clear depth 0, greater depth test;
- OpenGL 4.6: `glClipControl(GL_LOWER_LEFT, GL_ZERO_TO_ONE)`, clear depth 0, greater depth test;
- legacy сохраняет прежний depth path.

Near/far и draw distances настраиваются независимо. Floating origin уменьшает jitter, reversed-Z улучшает распределение точности depth, но ни один не отменяет conservative bounds.

## 9. Небо

Четыре текущие панорамы расширяются до 12 одинаковых по размеру слоёв в `TEXTURE_2D_ARRAY` / `sampler2DArray`.

Профиль каждого слоя сохраняет `enabled`, `depth`, `opacity`, `blend`, rotation и drift. Composition order вычисляется по глубине, звёзды остаются в пространственных группах, галактика — отдельным ресурсом.

Все слои читаются в одном fullscreen pass. Не добавляется texture unit/draw call на каждый новый слой. `TEXTURE` минимальной графики сохраняется.

## 10. Диагностика и управление

Системные свойства OpenGL и CLI DX12 получают эквивалентные настройки:

- pipeline: `auto/gpu/legacy`;
- GPU culling и occlusion on/off;
- mesh shaders on/off/auto;
- LOD/impostor on/off;
- distances и small-feature threshold;
- frames in flight;
- freeze culling и debug LOD/visibility view;
- benchmark output path.

Диагностика показывает выбранный путь и причину fallback. Ошибка компиляции/создания ресурса не маскируется сообщением об успешном GPU-driven режиме.

## 11. Метрики и стресс-тесты

### 11.1 Измерения

- average FPS, p95/p99 frame time;
- CPU scene preparation и submit time;
- GPU early cull, early draw, Hi-Z, late cull, late draw, sky и общий GPU time;
- candidates, frustum/distance/occlusion culled, early/late restored;
- instances и triangles по LOD, meshlets tested/drawn;
- API draw submissions и фактические indirect commands;
- upload bytes, capacities, overflow и allocations после warmup;
- delayed readback age и отсутствие per-frame full GPU wait.

DX12 timestamps используют timestamp query heap и queue frequency. OpenGL использует асинхронные timer queries. Дополнительно итоговый DX12 сценарий можно проверить PIX, но PIX не заменяет repeatable benchmark.

### 11.2 Обязательные сцены

1. **Baseline** — текущая маленькая сцена, проверка отсутствия регрессии.
2. **Dense 2000** — 2000 3D-объектов и 12 слоёв неба, 1080p.
3. **Planet 100K** — ближняя планета около 100 000 полигонов, все LOD и meshlet debug view.
4. **Planet fleet** — несколько тяжёлых планет и кораблей, проверка triangle reduction.
5. **Occlusion** — большая группа объектов полностью и частично перекрыта планетой; резкие повороты камеры.
6. **Origin** — те же относительные сцены около нуля и на очень больших absolute coordinates.
7. **Capacity** — переполнение active/command buffers без исчезновения critical objects и без corrupt draws.

### 11.3 Методика

- VSync off, тот же snapshot/seed, камера и настройки текстур;
- warmup 10 секунд, измерение 60 секунд;
- три прогона, сохраняются все JSON и медиана;
- сравнение `legacy`, `gpu без occlusion`, `gpu полный`;
- 1080p — основная приёмка; 1440p/4K измеряются отдельно и не смешиваются с ней;
- никакие FPS не объявляются до фактического отчёта на RX 9070 XT.

Целевой минимум для Dense 2000 — стабильные 60 FPS при p95 не выше 16,7 мс, но это цель, а не заранее обещанный результат. Главный критерий GPU-driven — измеримый выигрыш на крупной сцене без визуальных и логических ошибок; на маленькой сцене `auto` может выбрать более дешёвый legacy.

## 12. Тестирование

Unit/reference:

- CPU reference culling против GPU validation readback в отдельном debug-only тесте;
- граничные sphere/frustum и distance cases;
- LOD hysteresis и stable ID tie-breaking;
- indirect layout, command strides и buffer overflow;
- Hi-Z reduction для reversed-Z и нечётных размеров;
- floating origin для world-to-screen и picking;
- pool reuse/generation и отсутствие stale GPU references.

Интеграция:

- текущие OpenGL/DX12 тесты и visual compare;
- кадры legacy/GPU на статичной камере;
- последовательность поворотов/disocclusion без пропавших объектов;
- LOD/impostor captures;
- render smoke и star-motion tests;
- повторные запуски на предмет ресурсных утечек и неограниченного роста памяти/логов.

## 13. Этапы внедрения

1. Общие config, metrics, stress snapshot и baseline без смены изображения.
2. Frame arenas, persistent pools, убрать per-frame full wait и статические DX12 default heaps.
3. Floating origin и reversed-Z в обоих backend с visual/picking parity.
4. Indexed GPU-driven instance culling + LOD + indirect draw; legacy fallback.
5. Двухфазный Hi-Z и validation против CPU reference.
6. Impostor pipeline и texture-array небо на 12 слоёв.
7. Offline meshoptimizer meshlet/LOD import и DX12 mesh-shader path с capability fallback.
8. Полные стресс-тесты, профилирование, настройка `auto`, документация и финальные измеренные результаты.

Каждый этап оставляет ветку собираемой и сохраняет рабочий `legacy`.

## 14. Что сознательно не входит

- изменение игровой симуляции, saves и network schema;
- обязательный vendor-specific OpenGL mesh shader;
- ray tracing, deferred renderer и новая система материалов;
- depth prepass для всех объектов без доказанной выгоды — на 100K-модели он может удвоить vertex cost;
- async compute без профилируемой независимой работы;
- публикация неподтверждённых цифр FPS.

## 15. Технические источники

- Microsoft: [Indirect drawing and GPU culling](https://learn.microsoft.com/en-us/windows/win32/direct3d12/indirect-drawing-and-gpu-culling-) — compute-изменение indirect commands перед `ExecuteIndirect`.
- Microsoft: [Direct3D 12 mesh shader samples](https://learn.microsoft.com/en-us/samples/microsoft/directx-graphics-samples/d3d12-mesh-shader-samples-win32/) — meshlet pipeline и instancing.
- Microsoft: [Timing](https://learn.microsoft.com/en-us/windows/win32/direct3d12/timing) — timestamp queries и queue frequency.
- Khronos: [OpenGL 4.6 Core Profile](https://registry.khronos.org/OpenGL/specs/gl/glspec46.core.pdf) — compute, SSBO, indirect buffers и `gl_DrawID`.
- `zeux/meshoptimizer`: [репозиторий](https://github.com/zeux/meshoptimizer) и [MIT licence](https://github.com/zeux/meshoptimizer/blob/master/LICENSE.md) — meshlet generation и bounds для cluster culling.

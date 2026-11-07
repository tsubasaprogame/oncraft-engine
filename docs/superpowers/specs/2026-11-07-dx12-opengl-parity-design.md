# DX12: перенос текущего OpenGL-клиента

- **Дата:** 2026-11-07
- **Эталон:** `render-lwjgl`, прежде всего `LwjglMain.kt` и реально вызываемые им компоненты
- **Рабочая область:** только `render-dx12` и документация
- **Ветка:** `dx12-render-client`

## Цель и границы

Довести нативный DX12-клиент до функционального и визуального среза текущего внешнего OpenGL-клиента: панорама, небулярные слои, звёзды, небесные тела и корабли, режимы SPACE/PLANET/FACILITY, посадка, бой, диалоги, задания, темы, мышь/клавиатура и используемые боевые звуки.

Под «галактикой» здесь понимаются космическая панорама, каталог звёзд и текущая звёздная система из `RenderSnapshot`. Отдельного экрана галактической карты в `render-lwjgl` нет; Compose UI не переносится и новый игровой режим не выдумывается.

Изменения в `render-api`, `render-bridge`, домене, сохранениях и OpenGL-клиенте не требуются: DX12 использует существующий JSON Lines/TCP-контракт версии 1.

## Рассмотренные подходы

1. **Модульный нативный перенос — выбран.** Отдельные DTO, presentation, input, timelines, ресурсы и D3D12-рендереры. Даёт проверяемые компоненты и сохраняет один исполняемый файл без JVM в клиентском процессе.
2. **Встроить JVM/OpenGL в DX12-процесс.** Быстрее повторить код, но нарушает цель нативного клиента, добавляет interoperability и два графических стека. Отклонено.
3. **Сокращённая имитация экранов.** Меньше работы, но не обеспечивает реальные команды, состояние и дальнейшее сопровождение. Отклонено.

## Архитектура

### Протокол и модели

`scene/Snapshot.h` расширяется всеми полями `RenderContract.kt`: modules, weapons, shield reduction, combat/shots/targets, facilities/landing, dialogue/activities/rewards. Необязательные и JSON null поля обрабатываются без исключений; обязательные поля остаются строгими.

`net/RenderCommand` поддерживает все 16 видов команд и поля `slotIndex`, `targetId`, `sessionId`, `choiceId`. Генерация UUID, очередь pending commands, ACK и dedup снапшотов сохраняются.

### 3D и фон

- Существующие sphere/ship instancing, RH-камера, depth и resize остаются базой.
- WIC загружает PNG панорамы и двух небул один раз при инициализации.
- HLSL sky повторяет equirectangular projection, вращение по tick, насыщенность/яркость и premultiplied nebula-over. Для DX12 используются clip z `[0..1]`, а не буквально скопированные OpenGL `-1..1`.
- Каталог `stars.csv` парсится и валидируется. Geometry shader расширяет точки в экранные quads; additive blending и размер/цвет повторяют GLSL. Настройки stars/sky/brightness/saturation/glow/parallax доступны аргументами командной строки.
- Палитра тел, масштаб радиусов, PLANET ×4 и освещение соответствуют `GlRenderer.kt`.

### 2D и текст

Добавляется нативный `OverlayRenderer` на Direct2D + DirectWrite + WIC:

1. Presentation-модели формируют независимые от GPU данные экрана.
2. Direct2D рисует панели, линии, кольца, HP, маркеры, выстрелы, разрушения, диалоги и задания в CPU BGRA bitmap.
3. DirectWrite формирует русский текст, переносы, обрезку и измерение высоты.
4. Один D3D12 upload обновляет полноэкранную текстуру; HLSL quad накладывает её с pre-multiplied alpha после 3D.

Это устраняет самописный font atlas и сохраняет один UI layout для мыши, DPI и разных размеров окна. Растровый upload ограничен размером клиентской области; ресурсы не пересоздаются каждый кадр.

### Presentation и timelines

Портируются чистые правила OpenGL:

- `LocationPresentation`: заголовки, facility pips, посадка 90 тиков;
- `CombatPresentation`: HP игрока/цели, фаза и ход, weapon pips, дальность, цели, кольца и 8-тиковые лучи;
- `VolleyTimeline`: задержки залпов относительно уже прошедших тиков;
- `CombatDestructionTimeline`: одно 600-мс разрушение на переход HP `>0 → <=0`;
- `InteractionModalController`: диалог/задания, выбор activity, ACK gate, focus, scroll и темы DARK/LIGHT.

Presentation и timelines не вызывают Win32/D3D12 и покрываются обычными C++-тестами.

### Ввод и команды

Порядок обработки соответствует `LwjglMain.kt`: сначала modal interaction, затем режим location, затем autopilot/камера.

- SPACE: ЛКМ — autopilot или назначение цели; `1..9` — оружие; `A` — взвести всё; `X` — снять цели; Esc — очистить локальный выбор/закрыть modal; Space — START_TURN; `L` — REQUEST_LANDING; автоматический COMPLETE_LANDING после 90 тиков.
- PLANET: `1..9` — ENTER_FACILITY; `T` — TAKEOFF.
- FACILITY: Esc — LEAVE_FACILITY/CLOSE_DIALOGUE; `T` — TAKEOFF; `J` — START_HUB_DIALOGUE; Tab — задания; Enter/цифры/стрелки — выбор; PageUp/PageDown/Home/End и колесо — scroll; F2 — тема.
- ПКМ+drag и колесо вне modal продолжают управлять камерой.

Клики по кораблям используют проекцию и ближайший допустимый экранный bounding area. Повторный выбор, отключённые choices и повторная команда до ACK блокируются как в OpenGL.

### Аудио

Добавляется ограниченный XAudio2 backend для уже используемых WAV:

- engine loop игрока и не более семи ближайших движущихся NPC;
- laser/hit/explosion по боевой timeline;
- module_break только на новом переходе broken.

Позиции и listener повторяют `SpatialAudioCoordinates.kt`. Загрузка WAV выполняется один раз, voice-ресурсы ограничены и освобождаются при выходе. Отсутствие аудиоустройства или файла не останавливает рендер. Музыка и ambient, не вызываемые текущим `LwjglMain`, в этот перенос не добавляются.

## Ошибки и деградация

- Повреждённый обязательный JSON закрывает/отклоняет сообщение, а не применяет частичное состояние.
- Отсутствие optional combat/interaction означает отсутствие соответствующего overlay.
- Недоступные sky/stars/font/audio ресурсы дают предупреждение и безопасный fallback; базовая сцена остаётся рабочей.
- Resize с нулевой клиентской областью пропускает render/upload до восстановления окна.
- Один transport остаётся single-client; сравнения OpenGL/DX12 выполняются последовательно.

## Проверки и приёмка

Каждый этап получает failing test до реализации и отдельный коммит.

1. **Protocol:** полный fixture снапшота, null/default поля, сериализация всех команд и существующие bridge tests.
2. **Location/input:** чистые тесты посадки, взлёта, facility, weapon selection, target picking и interaction gate.
3. **Visual background:** компиляция всех HLSL, непустой sky/stars demo, camera movement, resize/DPI, последовательные снимки OpenGL/DX12.
4. **Combat:** unit tests presentation/timelines; живой combat stand; ACK и видимые HP/цели/выстрелы; разрушение отдельно отмечается только при фактическом HP `<=0`.
5. **Interaction:** синтетические dialogue/activity scenes и живой facility проход; русский текст, choices, scroll, mouse, клавиши, F2.
6. **Audio:** WAV decode/unit tests и лог создания/остановки voices; слышимость человеком отдельно не выдаётся за автоматически доказанную.
7. **Финал:** полная сборка, все нативные/Python/живые проверки, свежие метрики и размер EXE, визуальный просмотр снимков, обновление README/NOTES/render-acceptance.

Функциональный паритет означает одинаковые данные, доступные действия и компоновку. Пиксельная идентичность растеризации Direct2D/DirectWrite и OpenGL/STB не требуется и не будет заявляться без отдельного измерения.

# OnCraft — нативный DirectX 12-клиент

Отдельный Windows-клиент для существующего `render-bridge`. Игровая логика остаётся в JVM: клиент получает `RenderSnapshot` по TCP, интерполирует сцену, рисует тела и корабли через D3D12 и отправляет команды с подтверждениями.

## Требования

- Windows с поддержкой Direct3D 12;
- Visual Studio 2022 с компонентами C++ и Windows SDK;
- CMake 3.15 или новее;
- JDK, необходимый для запуска Gradle-моста;
- Python 3 — только для автоматических проверок и захвата окон.

## Сборка

Из корня репозитория:

```bash
powershell -ExecutionPolicy Bypass -File render-dx12/build.ps1
```

Либо напрямую через CMake:

```bash
cmake -S render-dx12 -B render-dx12/build
cmake --build render-dx12/build --config Debug
```

Исполняемый файл: `render-dx12/build/Debug/oncraft-render-dx12.exe`.

## Запуск с живым мостом

В первом терминале, из корня репозитория:

```bash
./gradlew :render-bridge:run --console=plain
```

Во втором:

```bash
./render-dx12/build/Debug/oncraft-render-dx12.exe
```

По умолчанию используется `127.0.0.1:4747`. Другой порт задаётся на обеих сторонах:

```bash
./gradlew :render-bridge:run -Doncraft.render.port=4748 --console=plain
./render-dx12/build/Debug/oncraft-render-dx12.exe --port 4748
```

Мост принимает одного клиента: подключение нового клиента отключает прежнего. Поэтому OpenGL- и DX12-клиенты нельзя одновременно подключить напрямую к одному порту; автоматическое визуальное сравнение запускает их последовательно против одного моста.

## Аргументы

| Аргумент | Назначение |
|---|---|
| `--port N` | TCP-порт моста, по умолчанию `4747` |
| `--probe N` | Подключиться на `N` секунд, записать статистику снапшота в `probe-result.txt` в текущем каталоге и завершиться без окна |
| `--demo` | Локальная демонстрационная сцена без подключения к мосту |
| `--frames N` | Отрисовать `N` кадров и завершиться; отключает VSync |
| `--hidden` | Скрыть окно; отключает VSync, обычно используется вместе с `--frames N` |

Без `--frames` и `--hidden` VSync включён. При `--frames N` клиент записывает `render-dx12/build/render-smoke.txt` относительно текущего рабочего каталога. Строка `FRAME TIME` содержит среднее и p95 времени вызова `Renderer::render` на CPU; это не изолированный GPU-замер и не полный FPS живого окна.

Примеры:

```bash
./render-dx12/build/Debug/oncraft-render-dx12.exe --demo --frames 60
./render-dx12/build/Debug/oncraft-render-dx12.exe --demo --hidden --frames 60
./render-dx12/build/Debug/oncraft-render-dx12.exe --port 4747 --probe 5
```

## Управление

| Действие | Результат |
|---|---|
| ЛКМ по космосу | Преобразовать точку в координаты плоскости и отправить `SET_AUTOPILOT` |
| `Space` в режиме `SPACE` | Отправить `START_TURN`; удержание клавиши не создаёт повторные команды |
| ПКМ + перетаскивание | Вращение орбитальной камеры |
| Колесо мыши | Приближение и отдаление камеры |
| `Alt+F4` | Закрыть окно |

После ответа моста заголовок окна показывает `ACK <команда>: ACCEPTED` либо `REJECTED` с доступными кодом и сообщением.

## Проверки

Запускать из корня репозитория после сборки:

```bash
./render-dx12/build/Debug/oncraft-dx12-scene-tests.exe
./render-dx12/build/Debug/oncraft-dx12-protocol-tests.exe
./render-dx12/build/Debug/oncraft-dx12-bridge-tests.exe
python render-dx12/tests/render_smoke.py
python render-dx12/tests/capture_demo.py
python render-dx12/tests/live_commands.py
python render-dx12/tests/live_probe.py
python render-dx12/tests/visual_compare.py
```

Первые три команды проверяют геометрию, интерполяцию, камеру, протокол и TCP-клиент. `render_smoke.py` проверяет ограниченный рендер и наличие метрик. `capture_demo.py` проверяет непустой кадр, управление камерой, resize и DPI-края. Живые скрипты сами управляют своими мостом и клиентом; их не следует запускать параллельно.

`visual_compare.py` сохраняет:

- `render-dx12/build/live-opengl.png`;
- `render-dx12/build/live-dx12.png`;
- `render-dx12/build/live-comparison.png`.

Успешное создание снимков само по себе не доказывает визуальный паритет: итоговый коллаж нужно просмотреть.

## Границы текущего среза

- Реализованы только команды `SET_AUTOPILOT` и `START_TURN`, а также управление камерой. Маппинг LWJGL-клавиш `L`, `1..9`, `A`, `X`, `Esc`, `T`, `Enter`, `J`, `Tab`, `F2` и остальных игровых действий не перенесён.
- Нет sky/starfield, текстовых, боевых и interaction-overlay, а также аудио.
- В режимах `PLANET` и `FACILITY` есть базовая сцена, но нет интерактивного интерфейса OpenGL-клиента.
- Позиции тел и корабля проверены на одном исходном снапшоте; освещение и оформление отличаются, пиксельный паритет не заявляется.
- Метрики ограниченного прогона не заменяют длительный нагрузочный тест и не измеряют доменную AI-симуляцию.

# TD-226: UI Themes (Шкурки и кастомизация интерфейса)

> **Статус (ревизия 2026-10-21):** ФИЧА НА БУДУЩЕЕ (после Фазы 4a)

## Суть

Цвета (терминал, пузыри, фон) и шрифты сейчас захардкожены в Compose. Игрок не может сменить стиль (например, на «зелёный терминал» или «неон 8000-го года»).

## Решение

1. Создать `data class UiTheme` (backgroundColor, playerBubbleColor, botBubbleColor, fontFamily, typewriterSpeedMs).
2. Использовать `CompositionLocal` (LocalUiTheme) в Compose для доступа к теме из любого компонента (включая `ChatLog`).
3. Вынести темы в JSON (`content/ui/themes/cyberpunk.json`), чтобы мододелы могли добавлять свои шкурки без перекомпиляции.
4. Заодно решить TD-213 (скорость печатной машинки) через `typewriterSpeedMs` в JSON.

## Зависимости

- Фаза 4a (Panel Registry)
- TD-213 (1500 мс в настройки)

# OnCraft Content Guide

Игровой контент загружается из JSON при bootstrap. Основной путь: `File*Source` → `RegistrySlices` → engines/runtime. Изменения JSON обычно не требуют правки Kotlin, но требуют перезапуска приложения и проверки ссылок.

## Каталоги

| Каталог | Содержимое |
|---|---|
| `activities/` | Activity-квесты: шаги, выборы, действия, награды и конфигурация экранов |
| `ai_profiles/` | Профили поведения NPC |
| `assets/` | Спрайты, фоны, звуки и другие игровые ресурсы |
| `blueprints/` | NPC/ship blueprints |
| `blueprints/defaults/` | Asset defaults для типов объектов |
| `dialogues/` | Диалоги и hub-диалоги |
| `factions/` | Фракции |
| `galaxy/` | Галактика, стартовая система и направленные маршруты |
| `hulls/` | Корпуса кораблей и базовые характеристики |
| `images/` | `manifest.json` и изображения Activity |
| `items/` | Предметы и товары |
| `markets/` | Рынки facilities |
| `minigames/` | JSON-конфигурации мини-игр |
| `modules/` | Корабельные модули |
| `social/` | Конфигурации социальных действий |
| `stats/` | Конфигурации статов и ресурсов |
| `systems/` | Полные описания отдельных систем |
| `templates/` | Общие templates; сейчас основной файл — `starter.json` |

`content/missions/`, `content/quests/`, `.qm` и `.qmm` не используются текущим runtime.

## Быстрый пример Activity

Создайте `content/activities/my_delivery.json`:

```json
{
  "id": "my_delivery",
  "kind": "WORK",
  "title": "Delivery",
  "description": "Visit Ironhold.",
  "source": "STATION",
  "giverFacilityId": "earth_market",
  "steps": [
    {
      "id": "visit_ironhold",
      "condition": { "type": "VISIT", "systemId": "ironhold" },
      "sceneText": "Arrive at Ironhold."
    }
  ],
  "reward": { "credits": 100 },
  "version": 1
}
```

Затем перезапустите игру и проверьте:

- файл появился в загруженных activities без ошибок JSON;
- `giverFacilityId`, `systemId` и reward item IDs существуют;
- все `nextStepId` и `Choice.nextStepId` указывают на реальные шаги;
- сценарий можно принять, пройти и завершить в UI.

Полная схема и список действий — [../docs/QUESTS.md](../docs/QUESTS.md). Галактика — [../docs/GALAXY.md](../docs/GALAXY.md).

## Связанные конфиги

Activity может ссылаться на:

```json
{
  "statConfigId": "corelib",
  "socialConfigId": "corelib"
}
```

Соответствующие файлы находятся в `stats/` и `social/`. ID конфига должен совпадать с загруженным ключом. Текстовые голоса хранятся в самой Activity: `authorLines` и `customerLines` — объекты, `compilerLines` — массив.

## Изображения

`Step.imageId` содержит ID из `images/manifest.json`, а не прямой путь. Манифест связывает ID с файлом; при bootstrap `FileImageManifestSource.verify` проверяет сам манифест и сообщает о проблемах.

Не следует считать, что каждая ссылка `imageId` или `locationId` уже проверяется отдельным валидатором: при добавлении таких полей нужна ручная проверка и тест сценария.

## Валидация при загрузке

`RegistrySlices` выполняет дедупликацию и запускает текущие проверки:

- аудио-ссылки и ресурсы;
- blueprint references;
- placeholders в Activity;
- связность графа Activity;
- согласованность `MechanicsConfig` с содержимым.

Ошибки и предупреждения выводятся в stderr. Валидация не заменяет прохождение контента: логический тупик или неверный геймплейный эффект может быть формально корректным JSON.

## Запуск для проверки

```powershell
# Compose Desktop
.\gradlew.bat :ui-desktop:run --console=plain

# Либо внешний рендер в двух терминалах
.\gradlew.bat :render-bridge:run --console=plain
.\gradlew.bat :render-lwjgl:run --console=plain
```

Пути к каталогам можно переопределить через `-Doncraft.<name>.dir=...`; production-настройки Compose находятся в `ui-desktop/build.gradle.kts`.

## Legacy examples

`docs/modding/examples/quest_template.qm` и `docs/modding/examples/mission_template.json` — исторические файлы для удалённых систем. Не копируйте их в новый контент. Остальные старые examples также нужно сверять с текущими моделями перед использованием; рабочим эталоном служат файлы из соответствующих каталогов `content/`.

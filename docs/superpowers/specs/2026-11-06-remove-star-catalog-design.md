# Удаление неиспользуемого звёздного каталога

Дата: 2026-11-06
Статус: согласованный объём удаления

## Наблюдение

Текущий игровой фон создаёт `SkyDomeRenderer` из панорамы и туманностей. `StarfieldRenderer` не создаётся в production-коде, а `stars.csv` нигде не загружается. Каталог Hipparcos, его конвертер и JVM-цепочка являются мёртвым кодом и ресурсами.

## Решение

Удалить всю отдельную цепочку каталога, не меняя текущий `SkyDomeRenderer`, панораму, туманности и настройки фона:

- `tools/input/hip_main.dat` и `tools/input/hipparcos-ReadMe.txt`;
- `tools/star_catalog.py`, `tools/test_star_catalog.py` и их кэши;
- `render-lwjgl/src/main/resources/render/stars.csv`;
- `render-lwjgl/src/main/resources/render/star-catalog-license.md`;
- `StarCatalog.kt`, `StarfieldRenderer.kt`, `StarCoordinates.kt`;
- их JVM/GL-тесты;
- используемые только этой цепочкой `star.vert` и `star.frag`;
- команду теста конвертера из `docs/render-earth-import.md`.

Лицензии Земли, облаков, панорамы, шрифтов и других используемых ресурсов не затрагиваются. Изменения пользователя в других файлах сохраняются.

## Проверка

После удаления поиск не должен находить ссылок на удалённые классы и ресурсы. Запускаются оставшиеся Python-тесты импорта и приёмки Земли, `./gradlew.bat :render-lwjgl:check` и нативная приёмка Земли с игровой сценой. Игровой кадр должен сохранить прежний фон космоса. Commit и push не выполняются без отдельной просьбы пользователя.

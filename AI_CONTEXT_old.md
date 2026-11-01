\[System.IO.File]::ReadAllBytes("$PWD\\AI\_CONTEXT.md")\[0..2] -join ","

\*\*Модули (16, обновлено после multiplayer)\*\*:

:core, :quest-model, :formula, :parser-qm, :parser-qmm,

:engine, :galaxy-model, :galaxy-engine, :player-model,

:player-engine, :multiplayer-model, :multiplayer-engine,

:save-model, :i18n, :ui-cli, :app



\*\*Мультиплеер (заглушка, 3 режима)\*\*:

\- TURN\_BASED — по очереди (D\&D)

\- BG3 — real-time with pause, инициатива

\- ASYNC — PBEM (play by email)

\- Команды: mode, players, turn, endturn, whoami, initiative

\- Save-секция "multiplayer" работает

\- Реальная сеть — потом, через NetworkTransport

## 11\. Что сделано в последней сессии



\- ✅ i18n (10 языков, EN + RU полные, 8 заглушек)

\- ✅ Multiplayer-заглушка (3 режима)

\- ✅ 220+ тестов

\- ⏳ Lua sandbox (обсуждается, но не начат)

\- ⏳ 8 архитектурных опор (см. раздел 3)

Отличная идея. Это называется handover-документ.txt

Отличная идея. Это называется \*\*handover-документ\*\* — чтобы при возвращении не начинать с нуля. Сохрани его в корень проекта как `AI\_CONTEXT.md`. При следующей сессии просто скинь мне его — я мгновенно в курсе.



\---



```markdown

\# AI\_CONTEXT.md — Handover для ассистента



> Этот файл — контекст для AI-ассистента. При новой сессии скинь его первым

> сообщением, и ассистент сразу поймёт проект, планы и особенности работы.



\## TL;DR



\- \*\*Проект\*\*: OnCraft — квест-движок в духе Space Rangers 2 на Kotlin/JVM.

\- \*\*Пользователь\*\*: одиночка, делает RPG. Архитектурное мышление, устаёт от долгих задач.

\- \*\*Состояние\*\*: 13 модулей, 200+ тестов, играбельный CLI. Save/load + i18n закрыты.

\- \*\*Планы\*\*: 8 архитектурных опор (шаблоны, наследование, сетка, actions, AI, events, UI, визуал).

\- \*\*Особенность\*\*: работаем через GigaCode. Он ошибается — проверяем каждый шаг.



\---



\## 1. Проект



\*\*Название\*\*: OnCraft

\*\*Тип\*\*: Движок для текстово-графической RPG (в духе Space Rangers 2)

\*\*Путь\*\*: `C:\\Users\\User\\IdeaProjects\\oncraft`

\*\*Стек\*\*: Kotlin 2.1.20, JVM 17, Gradle 8.13 (Kotlin DSL), Jackson 2.18, JLine 3.29, корутины

\*\*Терминал\*\*: Windows PowerShell 5.1 (НЕ 7), UTF-8 через `chcp 65001`



\*\*Модули (13)\*\*:

```

:core, :quest-model, :formula, :parser-qm, :parser-qmm,

:engine, :galaxy-model, :galaxy-engine, :player-model,

:player-engine, :save-model, :i18n, :ui-cli, :app

```
**Модули (20+, обновлено)**:
:core, :entity-model, :template-model, :quest-model, :formula,
:parser-qm, :parser-qmm, :engine, :galaxy-model, :galaxy-engine,
:player-model, :player-engine, :multiplayer-model, :multiplayer-engine,
:event-model, :event-engine, :save-model, :i18n, :ui-cli, :app

**Event Bus (готово)**:
- 18 типов событий (quest, player, galaxy, system)
- InMemoryEventBus с авто-append в InMemoryEventStore
- Движки публикуют: QuestEngine (5), GalaxyEngine (5), PlayerEngine (4)
- Команда `events [N]` в CLI
- Тесты: 40+

**i18n (готово)**:
- 10 языков: EN + RU полные, 8 заглушек
- Gradle-таск validatePropertiesEncoding
- Все .properties в UTF-8 без BOM


\*\*Что работает сейчас\*\*:

\- Квесты (.qm/.qmm) — локации, переходы, условия, действия

\- Формулы (свой язык: `hp > 0 \&\& ammo >= 10`, `random(1,6)`)

\- Галактика — системы, маршруты, топливо, прыжки
\- **Спавн NPC в системе** ✅ (Фаза 1 закрыта)
  - SystemSpawner: 3-6 кораблей по правилам зон
  - Det. seed = gameSeed.xor(systemId.hashCode())
  - 200 ед. от игрока, 50 ед. между
  - Видны в enter <system> → секция Contacts
\- **Системная карта в CLI** ✅
  - SystemMapRenderer: 50x20 ASCII, bounding box + Y-инверсия
  - Символы: @ игрок, * звезда, o планета, # станция, ^ jump, n NPC
  - Показывается in enter <system>, над списком Navigation/Contacts

\- Планеты с заведениями (космопорт, рынок, бар, верфь, больница, банк, правительство)

\- Игрок — кредиты, инвентарь, репутация, версия

\- Save/load с секциями (player, quest, galaxy, rng)

\- i18n — EN + RU полные, 8 заглушек (zh, es, de, fr, pt-BR, ja, ko, it)

\- GalaxyValidator, Random с seed

\- CLI с JLine, цвета, UTF-8



\*\*Тесты\*\*: 200+ (все зелёные).



\---



\## 2. Пользователь



\- \*\*Одиночка\*\*, делает большую игру. Не команда. Не студия.

\- \*\*Мыслит архитектурно\*\* — задаёт правильные вопросы про фундамент, а не только про фичи.

\- \*\*Растёт\*\* — от «как сделать квест-менеджер» до «нужны 8 опор архитектуры».

\- \*\*Устаёт\*\* от длинных задач (i18n и save/load были тяжёлыми).

\- \*\*Нужен отдых\*\* между крупными этапами. Не давить.

\- \*\*Ценит\*\* маленькие шаги, стоп после каждого, проверку в живом CLI.

\- \*\*Не любит\*\* когда GigaCode залезает в чужие модули или показывает diff без применения.



\*\*Стиль общения\*\*: русский. Технические термины — английские (OK). Предпочитает прямые ответы без воды.



\---



\## 3. Что запланировано — 8 архитектурных опор



Пользователь сам дошёл до этого списка. Это фундамент RPG.



| # | Опора | Модули | Зачем |

|---|---|---|---|

| 1 | \*\*Шаблоны\*\* | `:template-model` | Data-driven контент (Item, Ship, Character в JSON) |

| 2 | \*\*Наследование\*\* | `:entity-model` | OOP-иерархия (Entity → Damageable → Character/Ship) |

| 3 | \*\*Сетка мира\*\* | `:grid-model` | Пространство (Sector, Tile, BattleGrid) |

| 4 | \*\*Actions\*\* | `:action-model`, `:intent-model` | Единый конвейер действий для игрока/бота/LLM |

| 5 | \*\*Input + AI\*\* | `:input-model`, `:ai-model` | DecisionMaker: Human, Bot, LLM, Lua, Replay |

| 6 | \*\*Event Bus\*\* | `:event-model`, `:event-engine`, `:chat-model` | Центр всего: события, чат, логи, replay |

| 7 | \*\*UI-абстракция\*\* | `:ui-model` | UIRenderer: CLI, Compose, Web. Отделить UI от логики |

| 8 | \*\*Визуальный слой\*\* | `:asset-model`, `:visual-model` | Asset pipeline: спрайты, модели, эффекты (как в WC3) |



\*\*Порядок реализации\*\*:

```

✅ Фаза 0 (сделано):
core, entity, template, item, inventory,
character, ship, event, save, multiplayer, i18n

🔴 Фаза 1 — СЕЙЧАС:
10. :action-model                1-2 дня  ← КРИТИЧНО
11. :world-model                 2 дня
12. Integration tests            0.5 дня
13. :template-validator          2 часа

🟠 Фаза 2 — Пространство и бой:
14. :grid-model                  3-5 дней
15. :intent-model                1 день
16. :input-model + :ai-model     2 дня
17. :combat-engine               3-5 дней
18. :snapshot-model              1 день

🟡 Фаза 3 — Геймплей:
19. :dialogue-model              1 неделя
20. Missions + QuestGiver        1-2 недели
21. :chat-model                  1 день
22. Trading + Crafting           1 неделя

🟢 Фаза 4 — UI:
23. :ui-model                    2-3 дня
24. Refactor :ui-cli             2 дня
25. :render-compose (2D)         1-2 недели
26. :asset-model                 2-3 дня
27. :visual-model                2-3 дня

🔵 Фаза 5 — Расширения:
28. Network (real)               1-2 недели
29. Lua sandbox                  1 неделя
30. LLM-narrator                 1-2 недели
31. LLM-questgen                 1-2 недели
32. Voice (Piper TTS)            3-5 дней
33. :render-3d (опционально)     1-2 месяца

ВСЕГО: 6-9 месяцев до играбельной RPG (без 3D)

```



\*\*Ключевые решения\*\*:

\- \*\*2D сначала, 3D — если реально.\*\* Compose Desktop для 2D, libGDX для 3D.

\- \*\*LLM пишет JSON-шаблоны\*\*, а не код. Lua — только для нестандартной логики.

\- \*\*BG3-стиль + turn-based + async\*\* для мультиплеера.

\- \*\*Event Bus — центр всего\*\*. Чат, лог, replay, аналитика, UI — всё подписчики.



\---



\## 4. Особенности работы с GigaCode (КРИТИЧНО)



GigaCode — AI-ассистент в IDE. Работает, но \*\*имеет системные проблемы\*\*.



\### Частые ошибки GigaCode



| Ошибка | Пример | Как ловить |

|---|---|---|

| \*\*Показывает diff, но не применяет\*\* | «Шаг завершён» — а файла нет | `Get-Content <файл>` после каждого шага |

| \*\*Склеивает строки в properties\*\* | `cli.a=x\\ncli.b=y` (literal \\n) | `Select-String "ключ"` — должно быть отдельной строкой |

| \*\*Теряет параметры методов\*\* | `renderLocation(quest)` вместо `(quest, state, messages)` | Проверять сигнатуры |

| \*\*Забывает второй похожий метод\*\* | Поправит `handleLeave`, забудет `handleTakeOff` | Перечислять все методы явно |

| \*\*Залезает в чужие модули\*\* | Правка `:formula` при работе над `:ui-cli` | Явный запрет в промте |

| \*\*Создаёт дубликаты классов\*\* | `Messages.kt` в `:core` и `:i18n` | `Get-ChildItem -Recurse -Filter` |

| \*\*Использует `kotlin.Result`\*\* | Вместо `org.oncraft.core.errors.Result` | Проверять импорты |

| \*\*Записывает в CP1251\*\* | `???????` в properties | `chcp 65001; Get-Content -Encoding UTF8` |

| \*\*Создаёт BOM\*\* | `239,187,191` в начале | `\[System.IO.File]::ReadAllBytes()\[0..2]` |

| \*\*Заменяет `{0}` на `%s`\*\* | `Fuel: %s 2` в выводе | Проверка в живом CLI |

| \*\*Хардкодит вместо `messages.get`\*\* | `println("Not inside")` | `Select-String 'println\\("'` |

| \*\*Оставляет Unicode-декорации\*\* | `📍`, `─` в CLI | `Select-String "📍|─|│"` |

| \*\*«Улучшает» без запроса\*\* | Меняет API, добавляет поля | Жёсткие запреты в промте |



\### Правила работы с GigaCode



1\. \*\*Маленькие шаги.\*\* Один файл / одна концепция за раз. Стоп после каждого.

2\. \*\*Проверять с диска.\*\* `Get-Content <файл>` — не доверять отчётам.

3\. \*\*Явные запреты.\*\* «НЕ трогать :formula, :engine, :parser-\*».

4\. \*\*Проверка в CLI.\*\* Тесты не ловят `\\n` в properties и `%s`.

5\. \*\*Порядок в промте.\*\* Стоп после Шага 1, потом Шаг 2.

6\. \*\*Если залез не туда\*\* — «СТОП. Откати изменения в :formula».

7\. \*\*Если сломал — `git checkout -- <модуль>`\*\* и заново.



\### Формат промта для GigaCode



```text

\[ЧАСТЬ X — задача]



ЖЁСТКИЕ ПРАВИЛА

\- НЕ трогать :<список чужих модулей>.

\- Только :<целевые модули>.

\- <специфичные запреты>



\[Пошаговый план]



ПРОВЕРКА

&#x20;   .\\gradlew.bat :<модуль>:build --rerun-tasks

&#x20;   <команды для верификации>



ФОРМАТ ОТВЕТА

1\. Diff <файл1>.

2\. Diff <файл2>.

3\. Результат тестов.

4\. Стоп.



НАЧИНАЙ С ЧАСТИ 1. Покажи diff. Стоп.

```



\---



\## 5. Особенности окружения



\*\*Windows PowerShell 5.1\*\* (НЕ 7):

\- Нет `Format-Hex -Count`.

\- Нет многих новых параметров.

\- `Out-File -Encoding UTF8` добавляет \*\*BOM\*\* — не использовать.

\- Для UTF-8 без BOM: `\[System.IO.File]::WriteAllText($path, $text, \[System.Text.UTF8Encoding]::new($false))`.



\*\*Кодировка\*\*:

\- CLI: `chcp 65001` \*\*обязательно\*\* перед `app.bat`.

\- Properties: UTF-8 \*\*без BOM\*\*.

\- Русский текст в CLI: только ASCII для декораций (`-`, `|`, `+`, `=`).



\*\*Сборка\*\*:

```powershell

cd C:\\Users\\User\\IdeaProjects\\oncraft

.\\gradlew.bat clean build :app:installDist --rerun-tasks

chcp 65001

.\\app\\build\\install\\app\\bin\\app.bat

```



\*\*Алиасы PowerShell\*\* (можно добавить в `$PROFILE`):

```powershell

function oncraft { Set-Location C:\\Users\\User\\IdeaProjects\\oncraft }

function build-app { oncraft; .\\gradlew.bat clean build :app:installDist --rerun-tasks }

function run-app { \& C:\\Users\\User\\IdeaProjects\\oncraft\\app\\build\\install\\app\\bin\\app.bat }

```



\*\*JLine и dumb terminal\*\*:

\- `WARNING: Unable to create a system terminal, creating a dumb terminal` — норма.

\- `TYPE\_DUMB` фикс уже применён — используется `runWithBufferedReader`.

\- Prompt `> >` иногда дублируется на первой команде — не критично.



\---



\## 6. Правила проекта (сложились по ходу)



1\. \*\*Только ASCII в CLI и properties\*\* для декораций. Unicode `─ │ ╔ ═ ╗ 📍 ⚠` — ломаются в PowerShell.

2\. \*\*Плейсхолдеры — `{0}`, `{1}`\*\*, не `%s`. `Messages.get` конвертирует в `%1$s`.

3\. \*\*`Messages` не хранить в `object`\*\* (синглтон не может менять локаль). Только как параметр или в классе.

4\. \*\*`api` vs `implementation`\*\* в Gradle: библиотечные модули → `api`, прикладные → `implementation`.

5\. \*\*Иммутабельные состояния\*\* — каждое изменение = новый объект.

6\. \*\*`org.oncraft.core.errors.Result`\*\* — не `kotlin.Result`.

7\. \*\*Jackson-аннотации\*\* — `@JsonTypeInfo` + `@JsonSubTypes` для sealed, `@JsonCreator` + `@JsonProperty` для data-классов.

8\. \*\*`Fail on unknown properties = false`\*\* в ObjectMapper для save/load.

9\. \*\*Save-секции\*\* — Map<String, JsonNode>, не Map<String, Any>. Неизвестные секции сохраняются.

10\. \*\*Терминал — только `Get-Content`\*\* для проверки файлов после GigaCode.



\---



\## 7. Ключевые файлы



```

oncraft/

├── settings.gradle.kts                       ← 13 модулей

├── gradle/libs.versions.toml                 ← версии

├── app/build.gradle.kts                      ← mainClass, JVM args (UTF-8)

├── app/src/main/kotlin/org/oncraft/app/

│   ├── Main.kt                               ← точка входа

│   ├── save/GameSaveService.kt               ← (уже в :save-model)

│   └── save/sections/\*.kt                    ← Player, Quest, Galaxy, Rng

├── i18n/src/main/resources/i18n/

│   ├── messages\_en.properties                ← эталон

│   ├── messages\_ru.properties                ← русский

│   └── messages\_{zh,es,de,fr,pt-BR,ja,ko,it}.properties  ← заглушки

├── quests/

│   ├── example.qm                            ← рабочий квест

│   └── formula\_test.qm                       ← тесты формул

├── galaxy/

│   └── milky\_way.json                        ← (в app/src/main/resources)

├── saves/                                    ← save-файлы

└── AI\_CONTEXT.md                             ← этот файл

```



\---



\## 8. Первые шаги при возобновлении сессии



Когда пользователь вернётся после отдыха:



1\. \*\*Прочитать AI\_CONTEXT.md\*\* (этот файл).

2\. \*\*Проверить состояние\*\*:

&#x20;  ```powershell

&#x20;  cd C:\\Users\\User\\IdeaProjects\\oncraft

&#x20;  .\\gradlew.bat clean build :app:installDist --rerun-tasks

&#x20;  chcp 65001

&#x20;  .\\app\\build\\install\\app\\bin\\app.bat

&#x20;  ```

3\. \*\*Спросить у пользователя\*\*:

&#x20;  - Отдохнул ли?

&#x20;  - С чего начинаем?

&#x20;  - Есть ли новые идеи / изменения в планах?

4\. \*\*Предложить следующий шаг\*\* из плана (см. раздел 3).

5\. \*\*Не давить.\*\* Если устал — ждать.



\---



\## 9. Философия проекта



\- \*\*Маленькие шаги.\*\* Один модуль за раз. Стоп после каждого.

\- \*\*Фундамент важнее фич.\*\* Сначала архитектура — потом контент.

\- \*\*Data-driven.\*\* Контент в JSON, код — универсальный.

\- \*\*Без переписывания.\*\* Всё наращивается модулями, ядро не трогается.

\- \*\*Для одиночки.\*\* 6-12 месяцев до играбельной игры. Не догонять AAA.



\---



\## 10. Что НЕ делать



\- Не пихать всё в один модуль.

\- Не хардкодить строки.

\- Не использовать Unicode-декорации в CLI.

\- Не доверять отчётам GigaCode без проверки.

\- Не делать большие промты (8 частей в одном).

\- Не торопить пользователя.

\- Не залезать в чужие модули.

\- Не выбрасывать идеи пользователя — он мыслит архитектурно.



\---



\*Этот файл обновлять при значительных изменениях в плане или архитектуре.\*

\*Сохрани его в корень проекта. При новой сессии — скинь первым.\*

```
## 14. .properties файлы — КРИТИЧНЫЕ правила

### Проблемы, которые уже были
1. **CP1251** — PowerShell пишет в системной кодировке
2. **BOM** — `-Encoding UTF8` добавляет 3 байта (EF BB BF)
3. **Одна строка** — newlines заменяются пробелами.
   `Properties.load()` парсит только первый `=` в строке.
   Симптом: 18 ключей вместо 170, `cli.lang_changed = null`.

### Правила
1. **НИКОГДА** не использовать PowerShell `Set-Content` / `Out-File` / `Add-Content` для .properties.
2. **ИСПОЛЬЗОВАТЬ:**
   - GigaCode `write_file` (если пишет UTF-8 без BOM)
   - Kotlin-скрипт: `Files.writeString(path, content, Charsets.UTF_8)`
   - `[System.IO.File]::WriteAllText($path, $text, [System.Text.UTF8Encoding]::new($false))`
3. **Проверка после КАЖДОЙ правки .properties:**
   ```powershell
   chcp 65001
   $path = "i18n/src/main/resources/i18n/messages_ru.properties"
   $bytes = [System.IO.File]::ReadAllBytes($path)
   # LF count (должно быть 100+)
   ($bytes | Where-Object { $_ -eq 10 }).Count
   # CR count (должно быть 100+)
   ($bytes | Where-Object { $_ -eq 13 }).Count
   # Ключ читаем
   [System.Text.Encoding]::UTF8.GetString($bytes) -split "`r`n" |
       Select-String "cli.lang_changed"
   ```

### Валидатор (i18n/build.gradle.kts)
Добавлена проверка на "one-liner" файлы:
```kotlin
val newlineCount = bytes.count { it == 0x0A.toByte() }
val crCount = bytes.count { it == 0x0D.toByte() }
val totalNewlines = newlineCount + crCount
if (bytes.size > 1000 && totalNewlines < 50) {
    logger.error("File ${file.name}: only $totalNewlines newlines in ${bytes.size} bytes — looks like one-liner")
    failed = true
}
```

Проверка: `.\\gradlew.bat :i18n:validatePropertiesEncoding`

---

### Работа с .properties (КРИТИЧНО)

**НИКОГДА** не использовать PowerShell для записи `messages_*.properties`.

**Причины:**
1. `Set-Content` / `Out-File` → CP1251 на русской Windows
2. `-Encoding UTF8` → добавляет BOM (ломает парсер)
3. Даже `ReadAllText` + `WriteAllText` могут испортить, если читать без явной кодировки
4. **Newlines могут замениться пробелами** — `Properties.load()` видит только первый `=` в строке

**ПРАВИЛЬНО:**
1. GigaCode `write_file` (проверить, что UTF-8 без BOM)
2. Kotlin-скрипт: `Files.writeString(path, text, Charsets.UTF_8)`
3. В крайнем случае:
   ```powershell
   [System.IO.File]::WriteAllText($path, $text, [System.Text.UTF8Encoding]::new($false))
   ```
4. **После записи проверить:**
   ```powershell
   $bytes = [System.IO.File]::ReadAllBytes($path)
   ($bytes | Where-Object { $_ -eq 10 }).Count  # LF (должно быть 100+)
   ($bytes | Where-Object { $_ -eq 13 }).Count  # CR (должно быть 100+)
   ```


\---



\## Как использовать



1\. \*\*Сохрани этот файл\*\* в `C:\\Users\\User\\IdeaProjects\\oncraft\\AI\_CONTEXT.md`.

2\. \*\*Отдохни.\*\* Реально. Неделю, две — сколько нужно.

3\. \*\*Когда вернёшься\*\* — открой новую сессию со мной (или другим ассистентом), скинь `AI\_CONTEXT.md` первым сообщением.

4\. \*\*Продолжим с того же места.\*\* Ничего не потеряется.



\## Почему это работает



\- \*\*Мне\*\* — сразу понятен проект, без «а что вы делали раньше».

\- \*\*Другому ассистенту\*\* — то же самое. Не только я.

\- \*\*Тебе\*\* — если забудешь детали, откроешь файл и вспомнишь.

\- \*\*Git\*\* — если закоммитишь, файл в истории. Можно откатить и вернуться.



\## Опционально — можно добавить



Если хочешь ещё надёжнее:

\- `git log --oneline > docs/history.txt` — вся история коммитов.

\- `docs/DECISIONS.md` — почему приняли то или иное решение.

\- `docs/FUTURE\_IDEAS.md` — идеи на потом (LLM, голос, 3D).



\*\*Но и одного `AI\_CONTEXT.md` хватит.\*\*

### Gradle-кэш ловушка (критично)

`processResources` кэшируется. Если .properties изменился, но jar
не пересобрался — старая версия остаётся.

**Правило**: при любых изменениях в `src/main/resources/` использовать:
    .\gradlew.bat clean --rerun-tasks
    .\gradlew.bat build :app:installDist --rerun-tasks

Не `--rerun-tasks` без `clean`. Не просто `installDist`.

Это уже выстрелило дважды:
1. i18n properties в CP1251 в jar.
2. GalaxyRenderer старая версия после правок.

Профилактика: перед каждым CLI-тестом — `clean`.
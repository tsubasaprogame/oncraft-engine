package org.oncraft.render.api

import com.fasterxml.jackson.annotation.JsonInclude

const val RENDER_SCHEMA_VERSION: Int = 1

const val MAX_SHADER_MATERIAL_ID_LENGTH: Int = 64
private val SHADER_MATERIAL_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,64}$")

/** Stable local shader-material registry key grammar (not a path/URI/source). */
fun isValidShaderMaterialId(id: String): Boolean = SHADER_MATERIAL_ID_REGEX.matches(id)

enum class RenderMessageType { SNAPSHOT, COMMAND, COMMAND_ACK, PROTOCOL_ERROR, SNAPSHOT_DELTA }
enum class RenderWorldPhase { PLANNING, RESOLVING }
enum class RenderBodyKind { PLANET, MOON, STATION }
enum class RenderLocationKind { SPACE, PLANET, FACILITY }
enum class RenderCommandKind {
    START_TURN,
    SET_AUTOPILOT,
    HYPERJUMP,
    START_COMBAT,
    END_COMBAT,
    SET_WEAPON_TARGET,
    CLEAR_WEAPON_TARGET,
    REQUEST_LANDING,
    COMPLETE_LANDING,
    TAKEOFF,
    ENTER_FACILITY,
    LEAVE_FACILITY,
    START_HUB_DIALOGUE,
    CHOOSE_DIALOGUE,
    CLOSE_DIALOGUE,
    ACCEPT_ACTIVITY,
    CHOOSE_ACTIVITY,
    TURN_IN_ACTIVITY,
    BUY_MARKET_ITEM,
    SELL_MARKET_ITEM,
    REFUEL,

    /**
     * Race-demo vehicle input. All payload fields are optional and additive:
     * a command may update only throttle/steer/brake, request a handbrake
     * change, or teleport the car back to the start.
     */
    SET_VEHICLE_INPUT,

    /**
     * First-person demo input. All payload fields are optional and additive:
     * omitted axes keep the previous value; look deltas are raw mouse counts.
     */
    SET_FPS_INPUT,

    /**
     * RPG demo input. Uses the shared first-person axes/look fields plus the
     * additive attack/cast/interact buttons; omitted fields keep their value.
     */
    SET_RPG_INPUT,

    /**
     * IRON YARD demo input. Additive payload: [ironYardKeys] replaces the full
     * held keyboard set, [ironYardAction] carries one discrete UI action
     * (optionally `kind:arg`) and [ironYardValue] an optional numeric argument.
     */
    SET_IRON_YARD_INPUT,

    /**
     * Generic UI-document action forwarded from the native overlay.
     * Additive: [uiActionId] is the action id, [uiActionPayload] an optional
     * string payload. Hosts that do not handle it may reject as unsupported.
     */
    UI_ACTION,
}

data class RenderPoint(val x: Float, val y: Float)

/**
 * Необязательный floating render origin в мировых единицах (`Double`, f64).
 * Поле аддитивное: старые снапшоты его не содержат, клиент берёт `(0,0,0)`.
 */
data class RenderOrigin(val x: Double, val y: Double, val z: Double)

/**
 * Трёхмерный вектор в мировых единицах (`Double`, f64).
 *
 * Для позиций сущностей используется именно `Double`: вычитание render origin
 * выполняется до перевода в `f32`, поэтому сцена на 16 км не теряет точность.
 */
data class RenderVector3(
    val x: Double = 0.0,
    val y: Double = 0.0,
    val z: Double = 0.0,
)

/** Цвет в sRGB, каналы `0..1`. Альфа сохраняется, но базовый PBR-путь непрозрачный. */
data class RenderColor(
    val r: Float = 1f,
    val g: Float = 1f,
    val b: Float = 1f,
    val a: Float = 1f,
)

/** Примитив, которым клиент рисует сущность. */
enum class RenderMeshKind { BOX, SPHERE, CAPSULE }

/**
 * Универсальная сущность сцены: машина, элемент трассы, пропс.
 *
 * Позиция и поворот заданы в мировых единицах (метрах, `y` вверх), поворот —
 * углы Эйлера в радианах. Поле аддитивное: пустой список сериализуется так же,
 * как его отсутствие в старых снапшотах.
 */
data class RenderEntity(
    val id: String,
    val mesh: RenderMeshKind = RenderMeshKind.BOX,
    val position: RenderVector3 = RenderVector3(),
    val rotation: RenderVector3 = RenderVector3(),
    val scale: RenderVector3 = RenderVector3(1.0, 1.0, 1.0),
    /** Базовый цвет в sRGB. */
    val baseColor: RenderColor = RenderColor(),
    val metallic: Float = 0f,
    val roughness: Float = 0.5f,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val emissive: RenderColor? = null,
    /** Необязательный слой/тег для игрового кода; рендер его не интерпретирует. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val layer: String? = null,
)

/**
 * Один динамический экземпляр именованного импортированного модели.
 *
 * Контракт аддитивный, schema v1: канал `modelInstances` не сериализуется,
 * когда список пуст, поэтому старые снапшоты остаются байт-в-байт прежними.
 *
 * Единицы и поворот совпадают с [RenderEntity]:
 * - `position` — мировые метры (`Double`, f64), ось `y` вверх; клиент вычитает
 *   `renderOrigin` до перевода в `f32`;
 * - `rotation` — углы Эйлера в радианах, порядок YXZ (`rotation.y`, затем
 *   `rotation.x`, затем `rotation.z`), как у [RenderEntity];
 * - `scale` — множитель к локальным размерам модели.
 *
 * `tint` умножает базовый цвет материала модели (sRGB, `null` — белый),
 * `emissive` добавляется к эмиссии материала (`null` — без добавки). `layer`
 * — непрозрачный тег для игрового кода; рендер его не интерпретирует.
 * `modelId` ссылается на именованный ассет, зарегистрированный клиентом
 * (`--model <id>=<path>`); неизвестный id пропускается с однократным логом.
 *
 * Анимация аддитивна и поэкземплярна. `clip` — имя клипа скелетной модели
 * (`null` — прежнее общее проигрывание/стартовый клип), `clipTime` — секунды
 * внутри клипа. Для кроссфейда `nextClip`/`nextClipTime` задают входящий клип,
 * а `blendWeight` — его вес в `0..1` (0 — только `clip`, 1 — только `nextClip`).
 * `attachments` — дочерние модели, прикреплённые к костям этого экземпляра.
 */
data class RenderModelInstance(
    val id: String,
    val modelId: String,
    val position: RenderVector3 = RenderVector3(),
    val rotation: RenderVector3 = RenderVector3(),
    val scale: RenderVector3 = RenderVector3(1.0, 1.0, 1.0),
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val tint: RenderColor? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val emissive: RenderColor? = null,
    /** Необязательный слой/тег для игрового кода; рендер его не интерпретирует. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val layer: String? = null,
    /** Имя текущего клипа; `null` — общий/стартовый клип клиента. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val clip: String? = null,
    /** Время текущего клипа в секундах. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val clipTime: Double? = null,
    /** Входящий клип во время кроссфейда. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val nextClip: String? = null,
    /** Время входящего клипа в секундах. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val nextClipTime: Double? = null,
    /** Вес `nextClip` в диапазоне `0..1`; `null` — без кроссфейда. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val blendWeight: Double? = null,
    /** Дочерние модели на костях этого экземпляра. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val attachments: List<RenderBoneAttachment> = emptyList(),
    /** Optional stable local shader material ID (prevalidated registry key), not a path/URI/source. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val shaderMaterialId: String? = null,
) {
    init {
        require(shaderMaterialId == null || isValidShaderMaterialId(shaderMaterialId)) {
            "shaderMaterialId must be 1..64 ASCII [A-Za-z0-9_-]"
        }
    }
}

/**
 * Модель, прикреплённая к кости родительского [RenderModelInstance].
 *
 * Итоговая матрица — `instanceWorld * boneWorld * localOffset`, где
 * `position`/`rotation`/`scale` задают локальное смещение относительно кости
 * (метры, углы Эйлера YXZ в радианах, множитель масштаба). `modelId` ссылается
 * на зарегистрированный ассет; анимационные поля необязательны и дают
 * вложенной модели собственный клип/фазу/кроссфейд, как у
 * [RenderModelInstance]. Отсутствующие анимационные поля опускаются в JSON.
 */
data class RenderBoneAttachment(
    /** Имя кости-родителя в скелете модели-владельца. */
    val bone: String,
    /** Идентификатор зарегистрированной модели-потомка. */
    val modelId: String,
    val position: RenderVector3 = RenderVector3(),
    val rotation: RenderVector3 = RenderVector3(),
    val scale: RenderVector3 = RenderVector3(1.0, 1.0, 1.0),
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val clip: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val clipTime: Double? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val nextClip: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val nextClipTime: Double? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val blendWeight: Double? = null,
)

/**
 * Один настроенный сценой детерминированный эмиттер частиц.
 *
 * `presetId` ссылается на клиентский пресет `oncraft.particle-preset`
 * (`--particle-presets`). `position` — мировые метры (`Double`, f64), клиент
 * вычитает `renderOrigin` до перевода в `f32`; `rotation` — углы Эйлера YXZ
 * в радианах. `seed` и `ageSeconds` задают безсостояние-детерминированную
 * эмиссию. При заданном `attachId` эмиттер крепится к узлу/кости сцены
 * вместо мировых координат; `attachBone` уточняет кость. `scale` умножает
 * размер и скорость частиц, `tint` — цвет (sRGB). Необязательные поля не
 * сериализуются при `null`.
 */
data class RenderParticleEmitter(
    val id: String,
    val presetId: String,
    val seed: Long = 0,
    val ageSeconds: Double = 0.0,
    val position: RenderVector3 = RenderVector3(),
    val rotation: RenderVector3 = RenderVector3(),
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val attachId: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val attachBone: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val scale: Double? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val tint: RenderColor? = null,
)

/** Фаза заезда в необязательном гоночном HUD. */
enum class RenderRacePhase { COUNTDOWN, RACING, FINISHED }

/**
 * Необязательный гоночный HUD (скорость, круг, позиция, чекпоинт, времена кругов).
 *
 * Аддитивное поле schema v1: `raceHud` не сериализуется при `null`, поэтому
 * космические и старые гоночные снапшоты остаются байт-в-байт прежними.
 * Времена заданы в тиках симуляции 60 Гц; `null` — круг ещё не завершён.
 */
data class RenderRaceHud(
    /** Скорость игрока в метрах в секунду. */
    val speed: Double = 0.0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val nextCheckpointId: String? = null,
    val lapsCompleted: Int = 0,
    val lapCount: Int = 1,
    val phase: RenderRacePhase = RenderRacePhase.COUNTDOWN,
    val countdownRemainingTicks: Long = 0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val lastLapTicks: Long? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val bestLapTicks: Long? = null,
    val playerFinished: Boolean = false,
    /** Позиция игрока в классификации, с единицы. */
    val position: Int = 1,
    val totalCars: Int = 1,
)

/** High-level state of the optional RPG HUD. */
enum class RenderRpgPhase { EXPLORING, COMBAT, COMPLETE, DEFEATED }

/**
 * Optional RPG HUD channel: vitals, compass, quest tracker, interaction prompt
 * and banner. Additive schema-v1 JSON field; `null` hides the HUD and is not
 * serialized. Binary schema v2 does not carry this channel yet.
 */
data class RenderRpgHud(
    val phase: RenderRpgPhase = RenderRpgPhase.EXPLORING,
    val health: Int = 100,
    val maxHealth: Int = 100,
    val magicka: Int = 60,
    val maxMagicka: Int = 60,
    val stamina: Int = 100,
    val maxStamina: Int = 100,
    /** Player heading in degrees, 0 = +Z, clockwise (compass bearing). */
    val compassHeading: Double = 0.0,
    /** Objective bearing in degrees relative to facing (-180..180, 0 ahead). */
    val objectiveBearing: Double = 0.0,
    val objectiveDistance: Double = 0.0,
    val locationName: String = "",
    val questTitle: String = "",
    val questObjective: String = "",
    val questStep: Int = 1,
    val questStepCount: Int = 1,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val interactionPrompt: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val bannerTitle: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val bannerSubtitle: String? = null,
    val bannerTicksRemaining: Long = 0,
    /** 0..1 sword swing progress for the native first-person viewmodel. */
    val viewmodelSwing: Double = 0.0,
    /** 0..1 spell cast flash for the native first-person viewmodel. */
    val spellFlash: Double = 0.0,
)

/** One tuning stat bar in the IRON YARD garage. */
data class RenderIronYardSpecBar(
    val label: String = "",
    val fraction: Double = 0.0,
    val value: String = "",
)

/** One of the ten tuning options for the active category. */
data class RenderIronYardShopOption(
    val index: Int = 0,
    val label: String = "",
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val swatch: String? = null,
    val chosen: Boolean = false,
)

/** One driver/standings row. */
data class RenderIronYardRankRow(
    val place: Int = 0,
    val car: Int = 0,
    val name: String = "",
    val hp: Double = 0.0,
    val wrecked: Boolean = false,
    val score: Int = 0,
    val total: Double = 0.0,
    val player: Boolean = false,
)

/** One radar marker, coordinates in percent of the radar square. */
data class RenderIronYardRadarDot(
    val car: Int = 0,
    val x: Double = 50.0,
    val y: Double = 50.0,
    val player: Boolean = false,
    val danger: Boolean = false,
    val visible: Boolean = true,
)

/** One damage zone tile in the crash lab telemetry. */
data class RenderIronYardZone(
    val key: String = "",
    val label: String = "",
    val damage: Double = 0.0,
    val text: String = "",
)

/** One tire pressure chip. */
data class RenderIronYardTire(
    val key: String = "",
    val label: String = "",
    val pressure: Double = 0.0,
    val text: String = "",
    val flat: Boolean = false,
)

/**
 * Optional IRON YARD HUD and menu payload. Additive schema-v1 JSON channel;
 * `null` hides the entire overlay and is not serialized.
 */
/**
 * Одно звуковое событие IRON YARD (удар, отрыв детали, взрыв) в мировых единицах сцены.
 * Аддитивный тип контракта schema v1; пустой список в HUD не сериализуется.
 */
data class RenderIronYardSound(
    val kind: String = "",
    val x: Double = 0.0,
    val y: Double = 0.0,
    val z: Double = 0.0,
    val strength: Double = 1.0,
)

data class RenderIronYardHud(
    /** `menu`, `playing`, `paused` or `over`. */
    val state: String = "menu",
    /** `shop`, `test`, `inspect` or `none`. */
    val mode: String = "shop",
    val selectedCar: Int = 0,
    val category: Int = 0,
    val angleDegrees: Double = 0.0,
    val status: String = "",
    val specText: String = "",
    val hint: String = "",
    val note: String = "",
    val optionIndex: String = "",
    val paintVisible: Boolean = false,
    val paintValue: String = "#000000",
    val testLabel: String = "",
    val againLabel: String = "",
    val message: String = "",
    val summary: String = "",
    val boardText: String = "",
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val board: List<RenderIronYardRankRow> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val specBars: List<RenderIronYardSpecBar> = emptyList(),
    val presetActive: List<Boolean> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val options: List<RenderIronYardShopOption> = emptyList(),
    val speedKmh: Int = 0,
    val gear: String = "N",
    /** Nitro reserve `0..100`. */
    val nos: Double = 0.0,
    val boosting: Boolean = false,
    val timer: String = "2:00",
    val heatLabel: String = "",
    val signal: String = "",
    val signalSub: String = "",
    val signalCountdown: Int = 0,
    val stats: String = "",
    val damage: String = "",
    val tireWarn: String = "",
    val hpFraction: Double = 1.0,
    val rankTitle: String = "",
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val rankRows: List<RenderIronYardRankRow> = emptyList(),
    val labVisible: Boolean = false,
    val labInfo: String = "",
    val labText: String = "",
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val labZones: List<RenderIronYardZone> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val rubber: List<RenderIronYardTire> = emptyList(),
    val strikeEnabled: Boolean = true,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val radar: List<RenderIronYardRadarDot> = emptyList(),
    val muted: Boolean = false,
    val soundLabel: String = "Звук: вкл",
    val recoil: Boolean = true,
    val kickLabel: String = "Тряска: вкл",
    val velocityKmh: Int = 45,
    val angleTest: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val carNames: List<String> = emptyList(),
    /** Звуковые события, накопленные с прошлого снапшота; после выдачи буфер очищается. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val sound: List<RenderIronYardSound> = emptyList(),
)

/**
 * Визуальный канал сцены IRON YARD. Аддитивное поле schema v1, **JSON Lines
 * только**: binary schema v2 (protobuf) это поле не знает и теряет его при
 * перекодировании; для binary-канала нужен отдельный тикет.
 *
 * `null` у [RenderSnapshot.ironYardScene] — сцена не присылалась. Пустые
 * списки не сериализуются, поэтому старые снапшоты остаются байт-в-байт
 * прежними.
 */
data class RenderIronYardScene(
    /** Изменённые объекты сцены; индекс — позиция объекта в формате IYS1. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val objects: List<RenderIronYardObject> = emptyList(),
    /** Изменённые меш-геометрии (обновлённые вершины/нормали/индексы). */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val meshes: List<RenderIronYardMesh> = emptyList(),
    /**
     * Плоские следы колёс: 240 слотов по 12 `Double` (x, z, age, alpha, ...).
     * Пустой список — marks не меняются; [marksChanged] помечает явную
     * перезапись всех слотов.
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val marks: List<Double> = emptyList(),
    /** `true` — [marks] заменяет все 240 слотов целиком, а не дельту. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val marksChanged: Boolean = false,
)

/**
 * Один объект сцены IRON YARD (пустышка, меш-инстанс, камера, свет).
 *
 * Индекс — позиция объекта в исходной сцене IYS1 (формат `IYS1`, см.
 * `iron-yard-demo`). `position`/`rotation` — мировые метры/радианы, `scale` —
 * локальный множитель. `color` — sRGB `#rrggbb`; пустая строка — без tint.
 * `emissive` — добавка свечения `0..1`, `alpha` — прозрачность `0..1`,
 * `blend` — альфа-смешивание вместо opaque-пути.
 */
data class RenderIronYardObject(
    /** Индекс объекта в IYS1; `-1` — объект неизвестен клиенту. */
    val index: Int = -1,
    val position: RenderVector3 = RenderVector3(),
    /** Радианы, порядок Эйлера как у [RenderEntity] (YXZ). */
    val rotation: RenderVector3 = RenderVector3(),
    val scale: RenderVector3 = RenderVector3(1.0, 1.0, 1.0),
    val visible: Boolean = true,
    /** sRGB `#rrggbb`; пустая строка — без tint. */
    val color: String = "",
    /**
     * Добавка эмиссии `0..1`; `0` — без эмиссии. Для группового корня машины
     * (`kind=0`, меш не рисуется) хост IRON YARD передаёт здесь яркость стоп-сигналов
     * (`0.25` габарит, `1.0` тормоз, `0` вне заезда) для прикреплённых дочерних ламп
     * у native-клиента; на кузовные панели это поле корня не действует.
     */
    val emissive: Double = 0.0,
    val alpha: Double = 1.0,
    val blend: Boolean = false,
)

/**
 * Меш-геометрия IRON YARD: вершины/нормали/индексы для отрисовки.
 *
 * Координаты плоские (`positions` — по 3 `Double` на вершину, `normals` —
 * так же), индексы — `Int` по треугольнику. `objectIndex` — объект, к которому
 * привязана геометрия (индекс в IYS1); `-1` — геометрия вне объектов.
 * Transform-поля (`position`/`rotation`/`scale`) — локальный трансформ относительно
 * объекта, defaults как у [RenderIronYardObject].
 */
data class RenderIronYardMesh(
    /** Стабильный id меша внутри канала; `0` — не задан. */
    val id: Int = 0,
    /**
     * Индекс объекта, чьей мировой матрицей умножается локальная матрица меша
     * (`world[objectIndex] * local`); `-1` — без родительской матрицы, применяется
     * только локальная матрица самого меша (`position`/`rotation`/`scale`).
     */
    val objectIndex: Int = -1,
    /** Плоские позиции: по 3 `Double` на вершину; пусто — переиспользовать кэш по [id]. */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val positions: List<Double> = emptyList(),
    /**
     * Плоские нормали: по 3 `Double` на вершину. Пусто (и `positions` не пуст) —
     * native-клиент считает сглаженные нормали по переданным `positions`/`indices`
     * (для вмятин это точнее запечённых базовых нормалей и заметно меньше на проводе).
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val normals: List<Double> = emptyList(),
    /**
     * Плоские индексы треугольников. Если пусты при непустых `positions`, клиент
     * сначала переиспользует индексы кэшированного меша [id], затем (для мешей на
     * базе IYS1-объекта, `id` в `1_000_000 until 3_000_000`) — индексы базовой
     * геометрии объекта [objectIndex], и лишь для процедурного triangle soup строит
     * последовательные `0..n`.
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val indices: List<Int> = emptyList(),
    val visible: Boolean = true,
    /** sRGB `#rrggbb`; пустая строка — без tint. */
    val color: String = "",
    /** Добавка эмиссии `0..1`; `0` — без эмиссии. */
    val emissive: Double = 0.0,
    val alpha: Double = 1.0,
    val blend: Boolean = false,
    val position: RenderVector3 = RenderVector3(),
    val rotation: RenderVector3 = RenderVector3(),
    val scale: RenderVector3 = RenderVector3(1.0, 1.0, 1.0),
)

/** Примитив для GPU-скиннинга: двухкостный `BAR` или двухкостный `CAPSULE`. */
enum class RenderSkinnedMeshKind { BAR, CAPSULE }

/**
 * Скиннинг-сущность кадра.
 *
 * [palette] — плоский column-major массив 4x4 матриц по 16 `Double` на кость,
 * от 1 до 128 костей. Позиция и поворот заданы в мировых метрах/радианах,
 * поворот — углы Эйлера YXZ, как у [RenderEntity].
 */
data class RenderSkinnedEntity(
    val id: String,
    val mesh: RenderSkinnedMeshKind = RenderSkinnedMeshKind.BAR,
    val position: RenderVector3 = RenderVector3(),
    val rotation: RenderVector3 = RenderVector3(),
    val scale: RenderVector3 = RenderVector3(1.0, 1.0, 1.0),
    val baseColor: RenderColor = RenderColor(),
    val metallic: Float = 0f,
    val roughness: Float = 0.5f,
    /** Плоские column-major 4x4 матрицы, 16 `Double` на кость, 1..128 костей. */
    val palette: List<Double> = emptyList(),
)

/** Режим камеры для не space-сцен. */
enum class RenderCameraMode { ORBIT, CHASE, FIRST_PERSON }

/** Проекция кадра: перспектива по умолчанию или ортографическая (2D/изометрия). */
enum class RenderCameraProjection { PERSPECTIVE, ORTHOGRAPHIC }

/** Jackson value filter: omits the default `PERSPECTIVE` projection from JSON. */
internal class DefaultProjectionFilter {
    override fun equals(other: Any?): Boolean = other == RenderCameraProjection.PERSPECTIVE

    override fun hashCode(): Int = 0
}

/**
 * Необязательная камера кадра.
 *
 * `ORBIT` сохраняет прежнее поведение космической камеры. `CHASE` следует за
 * сущностью [targetId]: `distance` и `height` — метры, `yawOffset`/`pitchOffset`
 * добавляются к повороту цели, `fov` — вертикальный угол обзора в радианах.
 * `FIRST_PERSON` ставит камеру в точку [targetId] + `eyeHeight` и смотрит по
 * `yaw`/`pitch` (радианы). Все поля, кроме режима, необязательны; отсутствующие
 * значения клиент подставляет детерминированными default-ами.
 */
data class RenderCamera(
    val mode: RenderCameraMode = RenderCameraMode.ORBIT,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val targetId: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val distance: Double? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val height: Double? = null,
    val yawOffset: Float = 0f,
    val pitchOffset: Float = 0f,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val fov: Float? = null,
    /**
     * First-person eye position in world metres. When set, the client uses it
     * directly instead of `targetId + eyeHeight`. Additive schema-v1 field.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val eyePosition: RenderVector3? = null,
    /** First-person look yaw in radians; additive schema-v1 field. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val yaw: Float? = null,
    /** First-person look pitch in radians; positive looks up. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val pitch: Float? = null,
    /** First-person eye offset above the target entity origin, in metres. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val eyeHeight: Double? = null,
    /**
     * Projection model for the frame; additive schema-v1 field. Default
     * `PERSPECTIVE` is omitted from JSON so legacy payloads stay byte-identical.
     */
    @get:JsonInclude(
        value = JsonInclude.Include.CUSTOM,
        valueFilter = DefaultProjectionFilter::class,
    )
    val projection: RenderCameraProjection = RenderCameraProjection.PERSPECTIVE,
    /**
     * Vertical half-extent of the orthographic frustum in world metres;
     * additive schema-v1 field, omitted when unset.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orthoHalfHeight: Float? = null,
)

data class RenderModuleState(
    val slotIndex: Int,
    val moduleId: String,
    val enabled: Boolean,
    val energyAllocation: Int,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val broken: Boolean = false,
)

data class RenderWeapon(
    val slotIndex: Int,
    val moduleId: String,
    val damage: Int,
    val range: Int,
    val initiative: Int,
    val damageType: String,
)

data class RenderWeaponTarget(
    val slotIndex: Int,
    val targetId: String,
)

data class RenderShot(
    val shooterId: String,
    val targetId: String,
    val from: RenderPoint,
    val to: RenderPoint,
    val damage: Int,
    val moduleId: String,
    val slotIndex: Int,
    val damageType: String,
    val volleyIndex: Int,
    val delayTicks: Int,
)

data class RenderCombat(
    val turnNumber: Int,
    val resolutionTicksTotal: Int,
    val tickRemaining: Int,
    val sharedTargetId: String?,
    val weaponTargets: List<RenderWeaponTarget> = emptyList(),
    val lastShots: List<RenderShot> = emptyList(),
)

data class RenderShip(
    val id: String,
    val player: Boolean,
    val position: RenderPoint,
    val heading: Double,
    val speed: Double,
    val hullHp: Int,
    val maxHullHp: Int,
    val shieldHp: Int,
    val maxShieldHp: Int,
    val modelId: String,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val modules: List<RenderModuleState> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val weapons: List<RenderWeapon> = emptyList(),
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val shieldReductionPercent: Int = 0,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val autopilotTarget: RenderPoint? = null,
)

data class RenderBody(
    val id: String,
    val kind: RenderBodyKind,
    val position: RenderPoint,
    val radius: Float,
    val modelId: String,
    /** Радиус круговой орбиты в единицах карты; null — орбиты нет. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orbitRadius: Float? = null,
    /**
     * Для луны — id планеты-родителя, вокруг которой считается орбита.
     * null у планеты: центром орбиты служит звезда системы.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orbitParentId: String? = null,
    /**
     * Центр круга орбиты в координатах карты. Для планеты — центр её
     * гелиоцентрической орбиты, для обычной луны — позиция планеты,
     * для барицентрической пары — общий центр масс (может лежать вне
     * планеты). null — клиент считает центр по [orbitParentId]/звезде.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val orbitCenter: RenderPoint? = null,
)

/**
 * Звезда в центре системы. Рисуется клиентом как источник света и ореол;
 * на игровые правила не влияет.
 */
data class RenderStar(
    val starClass: String,
    val position: RenderPoint,
    val radius: Float,
)

data class RenderJumpPoint(
    val id: String,
    val targetSystemId: String,
    val position: RenderPoint,
    val radius: Float,
)

data class RenderFacility(
    val id: String,
    val name: String,
    val kind: String,
    val hubDialogueId: String? = null,
    val hubNpcId: String? = null,
)

data class RenderLanding(val targetId: String, val requestTick: Long)

data class RenderLocation(
    val kind: RenderLocationKind = RenderLocationKind.SPACE,
    val systemId: String = "",
    val planetId: String? = null,
    val facilityId: String? = null,
    val facilities: List<RenderFacility> = emptyList(),
    val landableTargetIds: List<String> = emptyList(),
    val pendingLanding: RenderLanding? = null,
)

data class RenderPlayer(
    val playerId: String,
    val name: String,
    val reputation: Map<String, Int> = emptyMap(),
)

data class RenderInteraction(
    val credits: Long,
    val player: RenderPlayer? = null,
    val dialogue: RenderDialogue? = null,
    val activities: List<RenderActivitySummary> = emptyList(),
    val market: RenderMarket? = null,
    /** Топливо галактического прыжка; null — клиент не знает запаса. */
    val fuel: RenderFuel? = null,
    /** Трюм: занятые единицы груза и вместимость корпуса. */
    val cargo: RenderCargo? = null,
)

/** Занятость трюма в единицах груза (`cargoCapacity` корпуса). */
data class RenderCargo(
    val used: Int,
    val capacity: Int,
)

/** Запас топлива для прыжков. [canRefuel] — игрок в порту и бак не полон. */
data class RenderFuel(
    val amount: Int,
    val capacity: Int,
    val refuelCost: Long = 0,
    val canRefuel: Boolean = false,
)

data class RenderMarket(
    val offers: List<RenderMarketOffer> = emptyList(),
)

data class RenderMarketOffer(
    val templateId: String,
    val kind: String,
    val price: Long,
    val ownedCount: Int,
    val canBuy: Boolean,
    val stock: Int? = null,
    val sellPrice: Long = 0,
    val sellableInstanceIds: List<String> = emptyList(),
)

/**
 * Один сегмент rich-text с семантическим токеном.
 *
 * `token` — строковый контракт (`default`, `credits`, `reputation`,
 * `reputation_negative`, `stat`, `flag`, `item`, `name`, `day`, `unknown`).
 * Клиент сам сопоставляет токен с палитрой; неизвестный токен деградирует
 * до обычного текста. Поля аддитивные: старые payload их не содержат.
 */
data class RenderTextSegment(
    val text: String,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val token: String? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val bold: Boolean = false,
)

/** Готовый rich-text: сегменты в порядке отрисовки. */
data class RenderRichText(
    val segments: List<RenderTextSegment> = emptyList(),
)

data class RenderDialogue(
    val sessionId: String,
    val dialogueId: String,
    val npcId: String,
    val title: String,
    val speaker: String,
    val body: String,
    val imageId: String? = null,
    val choices: List<RenderChoice> = emptyList(),
    val terminal: Boolean = false,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val richTitle: RenderRichText? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val richSpeaker: RenderRichText? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val richBody: RenderRichText? = null,
)

data class RenderChoice(
    val id: String,
    val text: String,
    val enabled: Boolean = true,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val richText: RenderRichText? = null,
)

enum class RenderActivityStatus { AVAILABLE, ACTIVE, READY_TO_TURN_IN }

data class RenderActivitySummary(
    val activityId: String,
    val title: String,
    val body: String = "",
    val objective: String? = null,
    val status: RenderActivityStatus,
    val readyToTurnIn: Boolean = false,
    val canAccept: Boolean = false,
    val canTurnIn: Boolean = false,
    val currentStepId: String? = null,
    val progress: Int = 0,
    val imageId: String? = null,
    val choices: List<RenderChoice> = emptyList(),
    val reward: RenderReward = RenderReward(),
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val richTitle: RenderRichText? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val richBody: RenderRichText? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val richObjective: RenderRichText? = null,
)

data class RenderReward(
    val credits: Long = 0,
    val items: List<RenderItemReward> = emptyList(),
    val reputation: Map<String, Int> = emptyMap(),
    val unlocks: List<String> = emptyList(),
    val nextActivityIds: List<String> = emptyList(),
)

data class RenderItemReward(val itemId: String, val count: Int)

sealed interface RenderServerMessage

data class RenderSnapshot(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val sequence: Long,
    val tick: Long,
    val systemId: String,
    val worldPhase: RenderWorldPhase,
    val ships: List<RenderShip>,
    val bodies: List<RenderBody>,
    val combat: RenderCombat? = null,
    val location: RenderLocation = RenderLocation(),
    val interaction: RenderInteraction? = null,
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val jumpPoints: List<RenderJumpPoint> = emptyList(),
    /** Звезда в центре системы; null — клиент рисует только тела. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val star: RenderStar? = null,
    val type: RenderMessageType = RenderMessageType.SNAPSHOT,
    /**
     * Необязательный floating origin для camera-relative рендера космоса.
     * Аддитивное поле schema v1: старые снапшоты декодируются с `null`.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val renderOrigin: RenderOrigin? = null,
    /**
     * Необязательный фиксированный коэффициент «метров на единицу карты»
     * для космической сцены. `null` — легаси-единицы клиента.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val spaceUnit: Double? = null,
    /**
     * Универсальные сущности сцены (машины, трасса, пропсы).
     *
     * Аддитивное поле schema v1: пустой список не сериализуется, поэтому
     * старые space-снапшоты остаются байт-в-байт прежними. Позиции — мировые
     * метры; клиент вычитает `renderOrigin` до перевода в `f32`.
     *
     * Binary schema v2 (protobuf) пока не знает об этом поле и при
     * перекодировании его теряет; JSON Lines schema v1 — полный канал.
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val entities: List<RenderEntity> = emptyList(),
    /**
     * Необязательная камера кадра. `null` — прежняя ORBIT-камера, следящая
     * за кораблём игрока. Поле аддитивное и не сериализуется при `null`.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val camera: RenderCamera? = null,
    /**
     * GPU-скиннинг-сущности. Аддитивное поле schema v1: пустой список не
     * сериализуется, поэтому старые снапшоты остаются байт-в-байт прежними.
     * Binary schema v2 (protobuf) передаёт тот же канал через
     * `RenderSkinnedEntity`.
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val skinnedEntities: List<RenderSkinnedEntity> = emptyList(),
    /**
     * Динамические экземпляры именованных импортированных моделей.
     * Аддитивное поле schema v1: пустой список не сериализуется, поэтому
     * старые снапшоты остаются байт-в-байт прежними. Binary schema v2
     * передаёт тот же канал полем `modelInstances` (103).
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val modelInstances: List<RenderModelInstance> = emptyList(),
    /**
     * Эмиттеры частиц. Аддитивное поле schema v1: пустой список не
     * сериализуется, поэтому старые снапшоты остаются байт-в-байт прежними.
     * Binary schema v2 передаёт тот же канал полем `particleEmitters` (104).
     */
    @get:JsonInclude(JsonInclude.Include.NON_EMPTY)
    val particleEmitters: List<RenderParticleEmitter> = emptyList(),
    /**
     * Необязательный гоночный HUD. Аддитивное поле schema v1: `null` — HUD
     * не выводится (космический режим или старый снапшот). Binary schema v2
     * пока не знает об этом поле и теряет его при перекодировании; JSON Lines
     * schema v1 — полный канал.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val raceHud: RenderRaceHud? = null,
    /**
     * Optional RPG HUD. Additive schema v1 field: `null` hides the HUD and is
     * not serialized; binary schema v2 drops it during re-encoding.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val rpgHud: RenderRpgHud? = null,
    /**
     * Optional IRON YARD shop/race HUD and menu state. Additive schema v1
     * field: `null` hides the HUD and is not serialized; binary schema v2
     * drops it during re-encoding.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val ironYardHud: RenderIronYardHud? = null,
    /**
     * Визуальный канал сцены IRON YARD. Аддитивное поле schema v1, JSON Lines
     * only: `null` означает, что сцена не присылалась и не сериализуется;
     * binary schema v2 пока не знает об этом поле и теряет его при
     * перекодировании.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val ironYardScene: RenderIronYardScene? = null,
) : RenderServerMessage

data class RenderCommand(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val kind: RenderCommandKind,
    val x: Int? = null,
    val y: Int? = null,
    val slotIndex: Int? = null,
    val targetId: String? = null,
    val sessionId: String? = null,
    val choiceId: String? = null,
    val quantity: Int? = null,
    /**
     * Race-demo vehicle input, additive schema-v1 payload for
     * [RenderCommandKind.SET_VEHICLE_INPUT]. Omitted fields keep the previous
     * value; throttle/steer are clamped to `-1..1`, brake to `0..1`.
     */
    val throttle: Double? = null,
    val steer: Double? = null,
    val brake: Double? = null,
    val handbrake: Boolean? = null,
    val reset: Boolean? = null,
    /**
     * First-person demo input, additive schema-v1 payload for
     * [RenderCommandKind.SET_FPS_INPUT]. Omitted fields keep the previous
     * value; axes are clamped to `-1..1`, look deltas are raw mouse counts.
     */
    val moveX: Double? = null,
    val moveZ: Double? = null,
    val jump: Boolean? = null,
    val sprint: Boolean? = null,
    val crouch: Boolean? = null,
    val lookYawDelta: Double? = null,
    val lookPitchDelta: Double? = null,
    val fire: Boolean? = null,
    val reload: Boolean? = null,
    /** RPG demo buttons, additive payload for [RenderCommandKind.SET_RPG_INPUT]. */
    val attack: Boolean? = null,
    val cast: Boolean? = null,
    val interact: Boolean? = null,
    /**
     * IRON YARD input, additive payload for
     * [RenderCommandKind.SET_IRON_YARD_INPUT]. `ironYardKeys` is the complete
     * set of held physical keyboard codes when present (`KeyW`, `Space`, ...);
     * `ironYardAction` is one discrete UI action (`go`, `test`, `tune:3:7`,
     * `paint:#ff5535`, ...); `ironYardValue` is an optional numeric argument.
     */
    val ironYardKeys: List<String>? = null,
    val ironYardAction: String? = null,
    val ironYardValue: Double? = null,
    /**
     * Generic UI-document action, additive payload for [RenderCommandKind.UI_ACTION].
     * `uiActionId` is the stable action id from the document; `uiActionPayload`
     * is an optional string payload (e.g. selection/key/value).
     */
    val uiActionId: String? = null,
    val uiActionPayload: String? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND,
)

data class CommandAck(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val commandId: String,
    val accepted: Boolean,
    val code: String? = null,
    val message: String? = null,
    val type: RenderMessageType = RenderMessageType.COMMAND_ACK,
) : RenderServerMessage

data class RenderProtocolError(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val code: String,
    val message: String,
    val type: RenderMessageType = RenderMessageType.PROTOCOL_ERROR,
) : RenderServerMessage

/**
 * Изменение одного корабля внутри дельты.
 *
 * Передаются только поля, которые могут меняться на тике. Паспорт корабля
 * (id, modelId, maxHullHp, modules, weapons) в дельту не входит: он приходит
 * полным снапшотом и живёт на клиенте до его смены.
 */
data class RenderShipDelta(
    val id: String,
    val position: RenderPoint? = null,
    val heading: Double? = null,
    val speed: Double? = null,
    val hullHp: Int? = null,
    val shieldHp: Int? = null,
    @get:JsonInclude(JsonInclude.Include.NON_NULL)
    val autopilotTarget: RenderPoint? = null,
    /** `true` — поле `autopilotTarget` в этой дельте задано и его надо заменить. */
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val clearsAutopilot: Boolean = false,
)

/**
 * Дельта полного [RenderSnapshot].
 *
 * ## Зачем
 *
 * Полный снапшот на 40 000 кораблях упирается в лимит строки TCP-сообщения
 * (8 388 608 байт) раньше, чем в возможности GPU. Дельта снимает этот
 * потолок: на тике меняются позиции и HP, а не модель и не модули.
 *
 * ## Правило применения
 *
 * Клиент обязан держать последний полный снапшот по `baseSequence`.
 * Дельта на неизвестную базовую последовательность не применяется — клиент
 * запрашивает полный снапшот. Это же правило спасает после переподключения.
 *
 * @param baseSequence `sequence` полного снапшота, к которому применима дельта
 * @param removedShipIds корабли, покинувшие систему с прошлого полного снапшота
 * @param addedShips корабли, вошедшие в систему; приходят целиком
 */
data class RenderSnapshotDelta(
    val schemaVersion: Int = RENDER_SCHEMA_VERSION,
    val sequence: Long,
    val baseSequence: Long,
    val tick: Long,
    val ships: List<RenderShipDelta> = emptyList(),
    val addedShips: List<RenderShip> = emptyList(),
    val removedShipIds: List<String> = emptyList(),
    val combat: RenderCombat? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val clearsCombat: Boolean = false,
    val location: RenderLocation? = null,
    val interaction: RenderInteraction? = null,
    @get:JsonInclude(JsonInclude.Include.NON_DEFAULT)
    val clearsInteraction: Boolean = false,
    val type: RenderMessageType = RenderMessageType.SNAPSHOT_DELTA,
) : RenderServerMessage

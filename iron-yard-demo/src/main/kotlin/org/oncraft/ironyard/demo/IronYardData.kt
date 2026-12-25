package org.oncraft.ironyard.demo

/** Static tables from the original IRON YARD • Derby Six game script. */
object IronYardData {
    val names = listOf(
        "01 VANDAL", "02 COMET", "03 BISON", "04 HEARSE", "05 WASP",
        "06 WARDEN", "07 BAJA", "08 REDLINE", "09 RALLY",
    )
    val numbers = listOf("81", "07", "49", "13", "28", "64", "35", "76", "12")
    val types = listOf(
        "Маслкар", "Спорткупе", "Пикап", "Катафалк", "Хот-хэтч",
        "Седан", "Baja · 4x4", "Дрэг · V8", "Ралли",
    )

    /** Drivetrain layout by car type: hot-hatch FWD, Baja 4x4 and Rally AWD, others RWD. */
    enum class DriveLayout { RWD, FWD, AWD }

    fun driveLayoutFor(carIdx: Int): DriveLayout = when (carIdx) {
        4 -> DriveLayout.FWD
        6, 8 -> DriveLayout.AWD
        else -> DriveLayout.RWD
    }

    /** [w, l, r, m, power] per car. */
    val params = listOf(
        doubleArrayOf(47.0, 119.0, 18.0, 1.15, 820.0),
        doubleArrayOf(44.0, 105.0, 17.0, 0.94, 895.0),
        doubleArrayOf(51.0, 127.0, 23.0, 1.44, 710.0),
        doubleArrayOf(48.0, 132.0, 19.0, 1.32, 735.0),
        doubleArrayOf(41.0, 91.0, 16.0, 0.81, 925.0),
        doubleArrayOf(49.0, 123.0, 19.0, 1.22, 790.0),
        doubleArrayOf(51.0, 127.0, 23.0, 1.53, 750.0),
        doubleArrayOf(47.0, 119.0, 18.0, 1.18, 885.0),
        doubleArrayOf(41.0, 91.0, 16.0, 0.89, 950.0),
    )

    /** [B, H, F] body dimensions per car. */
    val dims = listOf(
        intArrayOf(46, 68, 35), intArrayOf(44, 63, 28), intArrayOf(56, 90, 44),
        intArrayOf(50, 82, 39), intArrayOf(46, 72, 32), intArrayOf(49, 74, 38),
        intArrayOf(56, 90, 44), intArrayOf(46, 68, 35), intArrayOf(46, 72, 32),
    )

    /** Lengths used by the side-skirt builder: ([71,64,79,80,57,74,79,71,57][i] - r - 4) * 2. */
    val skirtLengths = intArrayOf(71, 64, 79, 80, 57, 74, 79, 71, 57)

    val cat = listOf(
        "Эмаль кузова", "Передний бампер", "Задний бампер", "Фары", "Задние фонари",
        "Решётка", "Капот и впуск", "Антикрыло", "Диски", "Крыша", "Боковые пороги",
        "Выхлоп", "Тонировка", "Окраска крыши", "Окраска капота", "Подвеска",
        "Трансмиссия", "Подача нитро", "Каркас шин",
    )

    val colors = listOf(
        "#f0442b", "#ffc128", "#fbf2d9", "#242a33", "#2779dc",
        "#14a997", "#97bf32", "#a552cb", "#e74d85", "#a2b3be",
    )
    val labels = listOf("Магма", "Янтарь", "Фарфор", "Графит", "Кобальт", "Бирюза", "Лайм", "Аметист", "Фуксия", "Титан")
    val series = listOf("Club", "Street", "Rally", "Sport", "Sprint", "Turbo", "Apex", "Baja", "Titan", "Outlaw")
    val native = listOf("#e66726", "#2176a0", "#626f46", "#352f45", "#c52d44", "#d6c9a3", "#168883", "#c43421", "#ffc329")

    /** Stock parts hidden when a tuned replacement group is installed for that category. */
    val CATS = listOf(
        emptyList(),
        listOf("ram", "bull"),
        listOf("tail"),
        listOf("lampL", "lampR"),
        listOf("redL", "redR"),
        listOf("mask"),
        listOf("boost"),
        listOf("spoiler"),
        emptyList(),
        listOf("bar"),
        emptyList(),
        listOf("pipe1", "pipe-1", "tip1", "tip-1"),
    )

    val presets = listOf(
        intArrayOf(0, 8, 8, 2, 3, 2, 4, 1, 5, 3, 9, 2, 3, 3, 3, 7, 2, 3, 9),
        intArrayOf(4, 1, 0, 7, 4, 5, 9, 3, 7, 0, 2, 7, 4, 2, 3, 6, 7, 8, 3),
        intArrayOf(7, 3, 2, 1, 9, 6, 6, 7, 4, 1, 4, 6, 7, 3, 3, 1, 1, 5, 1),
    )

    val tips = mapOf(
        18 to "Прочный корд замедляет утечку и защищает колесо от отрыва. Лёгкие шины быстрее разгоняются.",
        1 to "Массивная балка дольше держит лобовой удар, но замедляет разгон.",
        2 to "Защищает корму и выхлоп. Дополнительная масса влияет на инерцию.",
        6 to "Мощнее впуск — выше скорость. При отрыве прибавка пропадёт.",
        7 to "Стабилизирует заднюю ось на скорости, пока крыло на месте.",
        10 to "Пороги поглощают часть бокового удара, пока не сорваны.",
        15 to "От мягкой к жёсткой. Мягкая легче уходит в занос, жёсткая быстрее гасит крен.",
        16 to "Короткая передача даёт резкий старт, длинная — больше скорости.",
        17 to "От экономичного режима до мощного короткого импульса.",
    )

    /** Camera/options angles in degrees for each tuning category. */
    val categoryAngles = intArrayOf(42, 18, 166, 22, 156, 10, 34, 145, 78, 42, 76, 164, 56, 40, 26, 75, 43, 155, 88)

    val optionLabels15 = listOf("Мягкая", "Гравий", "Занос", "Улица", "Туринг", "Баланс", "Ралли", "Дерби", "Трек", "Жёсткая")
    val optionLabels16 = listOf("Старт", "Спринт", "Тяга", "Короткая", "Город", "Баланс", "Длинная", "Трасса", "Скорость", "Макс.")
    val optionLabels18 = listOf("Лайт", "Слик", "Спорт", "Шоссе", "Гравий", "Ралли", "Кросс", "Усил.", "Штурм", "Броня")

    val damageName = mapOf(
        "F" to "Передок", "B" to "Корма", "L" to "Левая дверь", "R" to "Правая дверь",
        "FL" to "Переднее Л", "FR" to "Переднее П", "BL" to "Заднее Л", "BR" to "Заднее П",
    )
    val labelsHit = listOf(
        "ЛОБ", "КОРМА", "ЛЕВАЯ ДВЕРЬ", "ПРАВАЯ ДВЕРЬ", "ПЕРЕДНЕЕ Л",
        "ПЕРЕДНЕЕ П", "ЗАДНЕЕ Л", "ЗАДНЕЕ П", "СКОЛЬЖЕНИЕ",
    )

    /** Mass, durability and break kind for each prop type. */
    data class PropType(val mass: Double, val hp: Double, val kind: String)

    val propTypes = mapOf(
        "DRUMX" to PropType(0.11, 70.0, "boom"),
        "DRUM" to PropType(0.11, 95.0, "oil"),
        "CONE" to PropType(0.004, 1e9, "plas"),
        "TIRES" to PropType(0.03, 55.0, "rub"),
        "CRATE" to PropType(0.025, 40.0, "wood"),
        "PALLET" to PropType(0.05, 75.0, "wood"),
        "POTTY" to PropType(0.05, 55.0, "plas"),
        "FRIDGE" to PropType(0.045, 60.0, "metal"),
        "WASHER" to PropType(0.05, 85.0, "metal"),
        "JERSEY" to PropType(1.25, 430.0, "heavy"),
        "DUMPSTER" to PropType(0.5, 280.0, "heavy"),
        "BILLBOARD" to PropType(0.12, 60.0, "metal"),
    )

    val propName = mapOf(
        "DRUMX" to "Бочка с топливом", "DRUM" to "Бочка", "CONE" to "Конус", "TIRES" to "Стопка шин",
        "CRATE" to "Ящик", "PALLET" to "Паллеты", "POTTY" to "Туалет", "FRIDGE" to "Холодильник",
        "WASHER" to "Стиралка", "JERSEY" to "Бетонный блок", "DUMPSTER" to "Контейнер", "BILLBOARD" to "Рекламный щит",
    )

    /** Known glass/light part keys that get shattered or deformed. */
    val glassKeys = setOf("wind", "rear", "portL", "portR")
    val hingeKeys = setOf("lampL", "lampR", "redL", "redR", "mask", "bull", "skirtL", "skirtR", "exhaust", "pipe1", "pipe-1", "tip1", "tip-1")
}

package org.oncraft.ui.desktop.world

import org.oncraft.activity.model.GroupActivity

/**
 * ACTIVITY Фаза 4b: что показывает правая панель — своё или общее.
 *
 * ## Почему вкладка, а не два экрана
 *
 * Как в D&D: у каждого свой лист персонажа, но партия делит кошелёк
 * и склад. Переключение на месте дешевле смены экрана и не сбивает
 * чтение — тот же принцип, что у `ViewSwitcher`.
 *
 * ## Почему вычисление здесь, а не в Composable
 *
 * Содержимое вкладки «ОБЩЕЕ» — это данные, и их надо проверять тестом
 * без Compose. Composable только рисует то, что вернула эта функция.
 */
object GroupPanelContent {

    /**
     * Общие показатели группы.
     *
     * @param group состояние группы или `null` в соло
     * @return пары «подпись → значение»; пусто — общих данных нет
     */
    fun sharedRows(group: GroupActivity?): List<Pair<String, String>> {
        // Соло: общего нет — вкладка бессмысленна, и UI её не покажет.
        if (group == null || group.isSolo) return emptyList()

        val rows = mutableListOf<Pair<String, String>>()

        // Участники: сколько их и кто дошёл до текущих точек сбора.
        rows += "Участники" to group.boards.keys.sorted().joinToString(", ")

        // Точки сбора: кто уже на месте. Показываем только непустые —
        // список всех шагов квеста игроку не нужен.
        group.syncArrivals
            .filterValues { it.isNotEmpty() }
            .toSortedMap()
            .forEach { (stepId, players) ->
                rows += "Сбор · $stepId" to players.sorted().joinToString(", ")
            }

        // Общие флаги: их видит вся группа.
        if (group.sharedFlags.isNotEmpty()) {
            rows += "Общие флаги" to group.sharedFlags.sorted().joinToString(", ")
        }

        return rows
    }

    /**
     * Стоит ли вообще показывать переключатель вкладок.
     *
     * В соло общего нет, и вкладка «ОБЩЕЕ» была бы пустой кнопкой.
     */
    fun shouldShowTabs(group: GroupActivity?): Boolean =
        group != null && !group.isSolo
}

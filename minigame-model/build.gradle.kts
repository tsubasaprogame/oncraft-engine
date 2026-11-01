plugins {
    alias(libs.plugins.kotlin.jvm)
}

/**
 * ACTIVITY Фаза 5: контракт мини-игр.
 *
 * Отдельный модуль **без зависимостей на `:activity-model` и UI**:
 * мини-игра — соседний слой, а не часть движка квестов. Иначе `ActivityEngine`
 * оброс бы боевой логикой, физикой и карточными правилами.
 *
 * Слой проверяется `LayerRulesTest`: `:minigame-model` не должен тянуть
 * ни UI, ни `:activity-model`.
 */
dependencies {
    // Конфиг игры грузится из JSON — нужны только аннотации.
    api(libs.jackson.databind)

    testImplementation(libs.kotlin.test)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    // Чтение Kotlin data-классов без пустых конструкторов.
    testImplementation(libs.jackson.module.kotlin)
}

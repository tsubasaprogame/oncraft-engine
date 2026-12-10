plugins {
    id("oncraft.kotlin-library")
}

/**
 * ACTIVITY Фаза 1: каталог примитивов.
 *
 * Содержит `PrimitiveEntry` и аннотацию `@PrimitiveDoc` (бывший
 * `:primitive-annotation`): аннотация нужна только авторам примитивов в
 * `:activity-model`, поэтому отдельный модуль с одним файлом не оправдан.
 *
 * KSP-процессор по-прежнему живёт отдельно в `:primitive-catalog-ksp` и
 * подключается только в `:activity-model`.
 */

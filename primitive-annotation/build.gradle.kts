plugins { alias(libs.plugins.kotlin.jvm) }

/**
 * ACTIVITY Фаза 1: аннотация `@PrimitiveDoc` для каталога квестовых примитивов.
 *
 * Отдельный минимальный модуль без тестов и без KSP:
 *  - авторы примитивов (activity-model) зависят только от аннотации;
 *  - процессор (:primitive-catalog-ksp) читает FQN из метаданных;
 *  - каталог (PrimitiveEntry) остаётся в :primitive-catalog.
 *
 * Никаких зависимостей — чистая аннотация, ноль накладных расходов.
 */

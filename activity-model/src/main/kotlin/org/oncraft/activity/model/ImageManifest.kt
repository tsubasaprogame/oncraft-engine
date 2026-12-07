package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 4a: каталог картинок для панелей квеста.
 *
 * ## Зачем манифест, а не прямое имя файла в JSON
 *
 * Если бы `quest-screen.json` ссылался на `"corelib/screen_d0.png"`, то:
 *
 * 1. Переименование файла ломало бы контент **молча** — путь собирается строкой,
 *    и опечатку видно только в рантайме на экране игрока.
 * 2. Не было бы способа проверить размеры и форматы **до** запуска.
 * 3. Поиск «где используется эта картинка» требовал бы грепа по всем JSON.
 *
 * Манифест даёт **одно место**, где перечислены все картинки с метаданными,
 * и валидатор может проверить ссылки заранее.
 *
 * ## Раскладка на диске
 *
 * Одна папка на квест, чтобы не было свалки:
 * ```
 * content/images/
 *   corelib/
 *     screen_d0_prologue.png
 *     lost_signal.jpg
 *   test/
 *     error.png
 * ```
 *
 * `id` при этом **плоский** (`corelib/screen_d0_prologue`) — папка нужна
 * человеку, а не загрузчику.
 */
data class ImageManifest(
    @JsonProperty("images")
    val images: List<ImageEntry> = emptyList(),
) {
    /** Найти запись по id. Возвращает `null`, если картинка не объявлена. */
    fun find(id: String): ImageEntry? = images.firstOrNull { it.id == id }

    /** Все объявленные id — для валидатора ссылок из `quest-screen.json`. */
    fun ids(): Set<String> = images.mapTo(LinkedHashSet()) { it.id }
}

/**
 * Одна запись каталога.
 *
 * @param id плоский идентификатор без расширения, с папкой: `corelib/screen_d0_prologue`
 * @param path путь относительно `content/images/`, **с** расширением
 * @param width ожидаемая ширина в пикселях — для проверки, что файл тот, что задуман
 * @param height ожидаемая высота в пикселях
 * @param maxBytes предел размера файла; защита от случайно вставленного 20-мегабайтного PNG
 */
data class ImageEntry(
    @JsonProperty("id")
    val id: String = "",

    @JsonProperty("path")
    val path: String = "",

    @JsonProperty("width")
    val width: Int = 0,

    @JsonProperty("height")
    val height: Int = 0,

    /** По умолчанию 4 МБ — с запасом к реальным фонам (текущий 548 КБ). */
    @JsonProperty("maxBytes")
    val maxBytes: Long = DEFAULT_MAX_BYTES,
) {
    companion object {
        const val DEFAULT_MAX_BYTES: Long = 4L * 1024L * 1024L
    }
}

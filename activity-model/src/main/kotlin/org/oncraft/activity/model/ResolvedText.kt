package org.oncraft.activity.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * ACTIVITY Фаза 6: значение, подставляемое в текст шага.
 *
 * ## Зачем отдельный тип, а не просто строка
 *
 * Текст с подстановкой должен **подсвечиваться по-разному в зависимости
 * от типа**: деньги золотым, отрицательная репутация красным, имена
 * циановым. Если резолвер возвращает плоскую строку, эта информация
 * теряется и восстанавливать её пришлось бы разбором текста обратно,
 * что хрупко.
 *
 * Поэтому резолвер возвращает **фрагменты**: текст + тип. UI красит
 * по типу; тесты проверяют по типу; валидатор тоже.
 *
 * @param text готовый к показу текст
 * @param kind тип значения — определяет цвет и начертание
 */
data class ResolvedFragment(
    val text: String,
    val kind: FragmentKind,
)

/**
 * ACTIVITY Фаза 6: тип подставленного значения.
 *
 * Закрытый список: LLM не должен придумывать свои типы, иначе любая
 * новая подсветка требует правки UI.
 */
enum class FragmentKind {
    /** Обычный авторский текст — не подсвечивается. */
    PLAIN,

    /** Деньги: `{credits}`. */
    CREDITS,

    /** Репутация: `{rep:pirates}`. Знак важен, поэтому цвет зависит от значения. */
    REPUTATION,

    /** Числовой стат квеста: `{stat:burnout}`. */
    STAT,

    /** Флаг: `{flag:tutorial_done}` → «да»/«нет». */
    FLAG,

    /** Предмет в инвентаре квеста: `{item:red_card}` → «есть»/«нет». */
    ITEM,

    /** Имя NPC или фракции: `{name:npc:sidorov}`. */
    NAME,

    /** Игровой день: `{day}`. */
    DAY,

    /**
     * Плейсхолдер, который не удалось разрешить.
     *
     * Не пустая строка и не молчаливый пропуск: текст остаётся видимым
     * как `{credits_total}`, чтобы ошибку контента было видно на экране,
     * а не только в логе валидатора.
     */
    UNKNOWN,
}

/**
 * ACTIVITY Фаза 6: результат разбора строки с плейсхолдерами.
 *
 * Содержит как фрагменты (для UI), так и список неизвестных плейсхолдеров
 * (для валидатора) — одна операция даёт и рендер, и диагностику.
 */
data class ResolvedText @JsonCreator constructor(
    @JsonProperty("fragments") val fragments: List<ResolvedFragment> = emptyList(),
    @JsonProperty("unknown") val unknown: List<String> = emptyList(),
) {
    /** Плоский текст — для тестов, логов и fallback без подсветки. */
    val plain: String get() = fragments.joinToString("") { it.text }

    /** Есть ли неразрешённые плейсхолдеры. */
    val hasUnknown: Boolean get() = unknown.isNotEmpty()
}

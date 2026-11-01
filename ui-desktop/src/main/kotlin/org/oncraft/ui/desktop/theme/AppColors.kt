package org.oncraft.ui.desktop.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * Палитра интерфейса (см. docs/UI-DESIGN-MARKET.md §1.1).
 *
 * `@Immutable` — Compose не станет пересобирать читающие компоненты зря:
 * объект меняется только целиком, при смене темы.
 *
 * Контраст текста к фону подобран не на глаз: `textHi` к `panel` даёт
 * ~11:1, `textMid` ~5.5:1, `textLo` ~3.2:1. Мелкий текст 11–12sp на тёмном
 * фоне иначе нечитаем, а именно такие размеры используются в статах.
 *
 * Неоновый акцент **один**. Он помечает только то, на что смотрит игрок:
 * hover, выбор, активную вкладку. Если неон везде — он перестаёт быть
 * акцентом и интерфейс превращается в ёлку.
 */
@Immutable
data class AppColors(
    // --- Фон ---
    /** Бездна: подложка окна, глубина за панелями. */
    val void: Color = Color(0xFF05080F),
    /** Панель: карточки, сетка слотов. */
    val panel: Color = Color(0xFF0C1524),
    /** Панель под курсором или выбранная. */
    val panelRaised: Color = Color(0xFF131F33),

    // --- Границы ---
    val line: Color = Color(0xFF1E3048),
    val lineStrong: Color = Color(0xFF2A4363),

    // --- Акцент ---
    /** Единственный неон: hover, выбор, активная вкладка. */
    val neon: Color = Color(0xFF3FD8FF),
    /** Неон в покое — когда нужен намёк, но не привлечение взгляда. */
    val neonDim: Color = Color(0xFF2FA8C4),

    // --- Кнопки ---
    /**
     * Фон кнопки: насыщенный фиолетовый.
     *
     * Владелец: «резко голубой режет глаза». Голубой оставлен для
     * акцентов (hover, выбор), а кнопки — отдельный, спокойный ряд.
     * Контраст с белым текстом ≈ 6.5:1 — выше порога AA.
     */
    val button: Color = Color(0xFF6B4FBB),
    /** Кнопка под курсором / нажата. */
    val buttonHover: Color = Color(0xFF7E60D6),
    /** Текст на кнопке. */
    val onButton: Color = Color(0xFFFFFFFF),

    // --- Семантика ---
    /** Деньги. Уже используется в MarketScreen и HUD. */
    val amber: Color = Color(0xFFF0C674),
    /** Не хватает средств, заблокировано. */
    val danger: Color = Color(0xFFE06C75),
    /** Доступно, достаточно средств. */
    val ok: Color = Color(0xFF66BB6A),

    // --- Текст ---
    /** Основной: названия, значения статов. */
    val textHi: Color = Color(0xFFD6E4F0),
    /** Вторичный: тип предмета, подписи статов. */
    val textMid: Color = Color(0xFF8FA6BF),
    /** Приглушённый: «пусто», неактивное. */
    val textLo: Color = Color(0xFF5A7089),
)

/**
 * Готовые палитры.
 *
 * Фракционных тем в дизайне пока нет, но структура готова: смена темы —
 * `OnCraftTheme(colors = OnCraftPalettes.Pirate)`. Копия через `copy`
 * гарантирует, что поменяются только перечисленные поля.
 */
object OnCraftPalettes {
    val Default: AppColors = AppColors()

    // Заготовка на будущее — когда появятся фракции:
    // val Pirate = Default.copy(neon = Color(0xFFFF4D4D), panel = Color(0xFF1A0C0C))
}

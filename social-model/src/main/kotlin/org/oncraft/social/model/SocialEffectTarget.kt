package org.oncraft.social.model

/**
 * На кого направлен эффект social-действия.
 *
 * SELF   — на игрока (игрок соврал — себе +5).
 * TARGET — на цель действия (игрок помог — цели +15).
 * TEAM   — на всю команду (задел на будущее, в corelib не используется).
 */
enum class SocialEffectTarget {
    SELF,
    TARGET,
    TEAM
}

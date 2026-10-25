package org.oncraft.blueprint.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Эффект, накладываемый оружием при попадании (TD-108b).
 *
 * Отдельный тип, а не поля в [WeaponSpec]: оружие либо накладывает эффект,
 * либо нет — это `null` или целый объект, а не три независимых поля,
 * которые можно заполнить вразнобой.
 *
 * ## Почему int, а не long
 *
 * Урон DoT сопоставим с уроном оружия (единицы-десятки), длительность —
 * в боевых ходах (обычно 2-5). Int достаточно, и он не тянет
 * неопределённость сравнения float через JVM.
 *
 * @param type имя эффекта (`BURN`, `BLEED`, `FREEZE`). Строкой, а не enum:
 *   новый эффект из контента не должен требовать правки Kotlin.
 * @param damagePerTick урон за боевой ход **до** редукции щитом/бронёй
 * @param ticks сколько боевых ходов эффект действует; 0 = не накладывается
 */
data class ApplyEffect @JsonCreator constructor(
    @JsonProperty("type") val type: String,
    @JsonProperty("damagePerTick") val damagePerTick: Int,
    @JsonProperty("ticks") val ticks: Int,
) {
    init {
        require(damagePerTick >= 0) {
            "ApplyEffect damagePerTick must be >= 0, got $damagePerTick"
        }
        require(ticks >= 0) {
            "ApplyEffect ticks must be >= 0, got $ticks"
        }
    }
}

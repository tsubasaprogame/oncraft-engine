package org.oncraft.app.combat

import org.oncraft.blueprint.model.ModuleRegistry
import org.oncraft.combat.model.ResolvedWeapon
import org.oncraft.combat.model.WeaponResolver
import org.oncraft.entity.model.Slot
import org.oncraft.ship.model.ShipInstance

/**
 * TD-20.1: реализация WeaponResolver через ModuleRegistry.
 *
 * :combat-engine не знает про :blueprint-engine — резолвер живёт тут, в :app.
 *
 * Поддерживает обе модели ссылки на модуль (TD-52 Ф2c):
 *  - `moduleId` — legacy, id шаблона напрямую (старые сейвы, стартовый корабль);
 *  - `moduleInstanceId` — id `ItemInstance` в inventory, шаблон ищется через
 *    переданный `instanceTemplateId`.
 *
 * Раньше резолвер читал только `moduleId`, из-за чего оружие, установленное
 * из инвентаря, в бою не стреляло (TD-154).
 *
 * @param instanceTemplateId резолвер `instanceId -> templateId`. Нужен потому,
 *   что `ShipInstance` не хранит inventory: слот знает только id инстанса.
 *   `null` — режим без поддержки инстансов (legacy-путь).
 * @param instanceDurability резолвер `instanceId -> прочность`. Нужен, чтобы
 *   сломанный модуль (`0`) не стрелял даже при включённом слоте.
 *   `null` — прочность не отслеживается, модуль считается живым.
 *
 * Post-MVP: проверять энергопотребление, перезарядку.
 */
class ModuleWeaponResolver(
    private val moduleRegistry: ModuleRegistry,
    private val instanceTemplateId: ((String) -> String?)? = null,
    private val instanceDurability: ((String) -> Int?)? = null,
) : WeaponResolver {

    override fun weaponsFor(ship: ShipInstance): List<ResolvedWeapon> {
        val result = mutableListOf<ResolvedWeapon>()
        for (slot in ship.slots) {
            val moduleId = slot.templateIdOf(instanceTemplateId) ?: continue
            val bp = moduleRegistry.get(moduleId) ?: continue
            val spec = bp.weaponSpec ?: continue

            // Решение 2026-10-21: управление энергией действует и в бою.
            // Выключенное/обесточенное оружие не стреляет; недокорм и форсаж
            // масштабируют урон так же, как статы корабля.
            if (!slot.isOperating) continue

            // Сломанный модуль не работает, даже если слот включён.
            val durability = slot.moduleInstanceId?.let { instanceDurability?.invoke(it) }
            if (durability != null && durability <= 0) continue

            // При сильном недокорме урон округляется вниз — такое оружие
            // не должно тратить такт на выстрел нулём.
            val effectiveDamage = (spec.damage * slot.efficiency).toInt()
            if (effectiveDamage <= 0) continue

            result += ResolvedWeapon(
                slotIndex = slot.index,
                moduleId = moduleId,
                damage = effectiveDamage,
                range = spec.range,
                initiative = spec.initiative,
                damageType = spec.damageType.name,
                // TD-108b: эффект при попадании кодируется строкой, чтобы
                // :combat-model не зависел от :blueprint-model.
                applyEffect = spec.applyEffect?.let { e -> "${e.type}:${e.damagePerTick}:${e.ticks}" },
                accuracy = spec.accuracy,
                autoRetarget = spec.autoRetarget,
                knockback = bp.stats["knockback"]?.toFloat() ?: 0f,
            )
        }
        return result
    }

    /**
     * TD-154: id шаблона модуля в слоте независимо от модели ссылки.
     * `moduleId` уже является templateId. Для `moduleInstanceId` шаблон
     * достаётся через `instanceTemplateId`; если резолвер не передан —
     * такой слот пропускается.
     */
    private fun Slot.templateIdOf(
        resolver: ((String) -> String?)?,
    ): String? = moduleId ?: moduleInstanceId?.let { resolver?.invoke(it) }
}

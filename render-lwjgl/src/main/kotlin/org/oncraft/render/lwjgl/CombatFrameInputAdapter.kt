package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase

enum class CombatInputKey(val weaponOrdinal: Int? = null) {
    WEAPON_1(0),
    WEAPON_2(1),
    WEAPON_3(2),
    WEAPON_4(3),
    WEAPON_5(4),
    WEAPON_6(5),
    WEAPON_7(6),
    WEAPON_8(7),
    WEAPON_9(8),
    ARM_ALL,
    CLEAR_TARGETS,
    CLEAR_LOCAL,
    START_TURN,
}

class CombatFrameInputAdapter(private val commandIds: () -> String) {
    private val controller = CombatInputController(commandIds)

    var snapshot: RenderSnapshot? = null
        private set
    var target: Vector3f = Vector3f()
        private set

    val armedSlots: Set<Int>
        get() = controller.armedSlots

    fun dispatchInput(snapshot: RenderSnapshot?, pollInput: () -> Unit) {
        this.snapshot = snapshot
        target = snapshot?.ships?.firstOrNull { it.player }
            ?.let {
                Vector3f(
                    it.position.x / SceneGeometry.WORLD_SCALE,
                    0f,
                    -it.position.y / SceneGeometry.WORLD_SCALE,
                )
            }
            ?: Vector3f()
        pollInput()
    }

    fun onKey(key: CombatInputKey): List<RenderCommand> {
        val current = snapshot?.takeIf { it.worldPhase == RenderWorldPhase.PLANNING }
            ?: return emptyList()
        if (key.weaponOrdinal != null) {
            val weapon = current.ships.firstOrNull { it.player }
                ?.weapons
                .orEmpty()
                .sortedBy { it.slotIndex }
                .getOrNull(key.weaponOrdinal)
            if (weapon != null) controller.toggleWeapon(weapon.slotIndex)
            return emptyList()
        }
        return when (key) {
            CombatInputKey.ARM_ALL -> {
                controller.armAll(current)
                emptyList()
            }
            CombatInputKey.CLEAR_TARGETS -> controller.clearTargets(current)
            CombatInputKey.CLEAR_LOCAL -> {
                controller.clearLocal()
                emptyList()
            }
            CombatInputKey.START_TURN -> listOf(
                RenderCommand(
                    commandId = commandIds(),
                    kind = RenderCommandKind.START_TURN,
                ),
            )
            else -> emptyList()
        }
    }

    fun assign(targetId: String?): List<RenderCommand> =
        snapshot
            ?.takeIf { it.worldPhase == RenderWorldPhase.PLANNING }
            ?.let { controller.assign(targetId, it) }
            .orEmpty()
}

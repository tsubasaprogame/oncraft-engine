package org.oncraft.fps

/** Complete immutable state of one FPS world tick. */
data class FpsSnapshot(
    val tick: Long,
    val player: FpsPlayerState,
    val camera: FpsCameraState,
    val weapon: FpsWeaponState,
    val targets: List<FpsTarget>,
    val shots: List<FpsShot>,
    val arena: List<FpsArenaPart>,
)

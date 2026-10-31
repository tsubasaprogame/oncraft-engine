package org.oncraft.app.slices.session.location

import org.oncraft.entity.model.Coordinates

data class LandingPlan(
    val systemId: String,
    val targetId: String,
    val parentPlanetId: String?,
    val approach: Coordinates,
)

package org.oncraft.galaxy.model

/**
 * TD-4 migration: redirect legacy galaxy.model types to space.model.
 * Keep these aliases until all consumers switch to :space-model directly.
 *
 * Deprecated in spirit - new code should import from org.oncraft.space.model.
 */
typealias StarSystem = org.oncraft.space.model.StarSystem
typealias Planet = org.oncraft.space.model.Planet
typealias Facility = org.oncraft.space.model.Facility
typealias FacilityType = org.oncraft.space.model.FacilityType
typealias PlanetType = org.oncraft.space.model.PlanetType
typealias Coordinates = org.oncraft.space.model.GalaxyCoordinates

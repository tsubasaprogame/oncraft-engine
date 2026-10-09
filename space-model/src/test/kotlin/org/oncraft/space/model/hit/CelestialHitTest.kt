package org.oncraft.space.model.hit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CelestialHitTest {

    @Test
    fun empty_list_returns_null() {
        val r = resolveCelestialHit(0f, 0f, emptyList())
        assertNull(r)
    }

    @Test
    fun click_inside_planet_returns_planet() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Planet("earth"), 100f, 100f, 20f)
        )
        val r = resolveCelestialHit(105f, 105f, list)
        assertEquals(CelestialHit.Planet("earth"), r)
    }

    @Test
    fun click_outside_planet_returns_null() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Planet("earth"), 100f, 100f, 20f)
        )
        val r = resolveCelestialHit(200f, 200f, list)
        assertNull(r)
    }

    @Test
    fun moon_takes_priority_over_planet_when_overlapping() {
        // Moon at same screen position, smaller radius, planet bigger
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Planet("earth"), 100f, 100f, 40f),
            CelestialScreenInfo(CelestialHit.Moon("luna", "earth"), 100f, 100f, 10f),
        )
        val r = resolveCelestialHit(100f, 100f, list)
        assertEquals(CelestialHit.Moon("luna", "earth"), r)
    }

    @Test
    fun click_on_edge_of_radius_is_inside() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Planet("earth"), 100f, 100f, 20f)
        )
        // Exactly on radius (dist == radius)
        val r = resolveCelestialHit(120f, 100f, list)
        assertEquals(CelestialHit.Planet("earth"), r)
    }

    @Test
    fun click_just_outside_radius_is_outside() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Planet("earth"), 100f, 100f, 20f)
        )
        val r = resolveCelestialHit(120.1f, 100f, list)
        assertNull(r)
    }

    @Test
    fun two_separate_planets_pick_the_clicked_one() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Planet("earth"), 100f, 100f, 20f),
            CelestialScreenInfo(CelestialHit.Planet("mars"), 300f, 300f, 20f),
        )
        val r = resolveCelestialHit(305f, 300f, list)
        assertEquals(CelestialHit.Planet("mars"), r)
    }

    @Test
    fun click_inside_station_returns_station() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Station("earth_station"), 100f, 100f, 15f)
        )
        val r = resolveCelestialHit(105f, 105f, list)
        assertEquals(CelestialHit.Station("earth_station"), r)
    }

    @Test
    fun station_takes_priority_over_larger_planet() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Planet("earth"), 100f, 100f, 40f),
            CelestialScreenInfo(CelestialHit.Station("earth_station"), 100f, 100f, 15f),
        )
        val r = resolveCelestialHit(100f, 100f, list)
        assertEquals(CelestialHit.Station("earth_station"), r)
    }

    @Test
    fun click_outside_station_returns_null() {
        val list = listOf(
            CelestialScreenInfo(CelestialHit.Station("earth_station"), 100f, 100f, 15f)
        )
        val r = resolveCelestialHit(200f, 200f, list)
        assertNull(r)
    }
}

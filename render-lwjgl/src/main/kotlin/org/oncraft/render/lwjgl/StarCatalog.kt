package org.oncraft.render.lwjgl

import java.io.InputStream

data class StarRecord(
    val id: String,
    val raDegrees: Double,
    val decDegrees: Double,
    val parallaxMas: Double,
    val magnitude: Double,
    val colorIndex: Double?,
) {
    val distancePc: Double get() = 1_000.0 / parallaxMas
}

class StarCatalog private constructor(
    val stars: List<StarRecord>,
    val rejectedCount: Int,
) {
    companion object {
        private const val HEADER = "id,ra_deg,dec_deg,parallax_mas,magnitude,color_index"

        fun load(
            stream: InputStream?,
            warning: (String) -> Unit = { System.err.println(it) },
        ): StarCatalog {
            if (stream == null) {
                warning("Star catalog is unavailable; using dark background")
                return StarCatalog(emptyList(), 0)
            }
            return try {
                stream.bufferedReader().useLines { lines ->
                    val iterator = lines.iterator()
                    require(iterator.hasNext() && iterator.next() == HEADER) { "invalid star catalog header" }
                    val stars = mutableListOf<StarRecord>()
                    var rejected = 0
                    for (line in iterator) {
                        val fields = line.split(',', limit = 7)
                        if (fields.size != 6) {
                            rejected++
                            continue
                        }
                        try {
                            val id = fields[0]
                            val raDegrees = fields[1].toDouble()
                            val decDegrees = fields[2].toDouble()
                            val parallaxMas = fields[3].toDouble()
                            val magnitude = fields[4].toDouble()
                            val colorIndex = fields[5].takeIf(String::isNotEmpty)?.toDouble()
                            require(id.isNotEmpty())
                            require(raDegrees.isFinite() && raDegrees >= 0.0 && raDegrees < 360.0)
                            require(decDegrees.isFinite() && decDegrees >= -90.0 && decDegrees <= 90.0)
                            require(parallaxMas.isFinite() && parallaxMas > 0.0)
                            require(magnitude.isFinite())
                            require(colorIndex == null || colorIndex.isFinite())
                            stars += StarRecord(id, raDegrees, decDegrees, parallaxMas, magnitude, colorIndex)
                        } catch (_: NumberFormatException) {
                            rejected++
                        } catch (_: IllegalArgumentException) {
                            rejected++
                        }
                    }
                    if (rejected > 0) {
                        warning("Star catalog loaded=${stars.size} rejected=$rejected")
                    }
                    StarCatalog(stars.toList(), rejected)
                }
            } catch (error: Exception) {
                warning("Star catalog is unreadable; using dark background: ${error.message}")
                StarCatalog(emptyList(), 0)
            }
        }
    }
}

package org.oncraft.app.save.sections

import org.oncraft.save.model.SaveSection
import org.oncraft.save.model.stubs.RngState

class RngSaveSection(
    private val seedProvider: () -> Long
) : SaveSection {
    override val sectionId: String = "rng"
    override val sectionVersion: Int = 1
    override fun serialize(): Any = RngState(seed = seedProvider())
}

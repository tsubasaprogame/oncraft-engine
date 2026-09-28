package org.oncraft.app.slices.domain

import org.oncraft.app.slices.core.AppConfig
import org.oncraft.app.slices.core.CoreSlices
import org.oncraft.app.slices.registry.RegistrySlices

/**
 * TD-6c: DomainSlices — engines.
 *
 * Правило: Domain НЕ знает про UI. Detekt-правило позже.
 * Engines принимают registry и core, работают через них.
 *
 * ПРИМЕЧАНИЕ: заглушка. Реальные engines — под-шаг 4b после recon.
 */
data class DomainSlices(
    val placeholder: Unit = Unit,
) {
    companion object {
        fun load(
            config: AppConfig,
            core: CoreSlices,
            registry: RegistrySlices,
        ): DomainSlices {
            return DomainSlices()
        }
    }
}

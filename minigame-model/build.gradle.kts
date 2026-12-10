plugins { id("oncraft.jackson-library") }

/**
 * ACTIVITY phase 5: minigame contract.
 *
 * Intentionally independent of `:activity-model` and the UI: a minigame is a
 * self-contained system, not an Activity step. LayerRulesTest enforces that
 * this module depends on neither UI nor `:activity-model`.
 */
dependencies {
    // JSON configuration only; no domain or engine dependency.
}

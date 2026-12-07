package org.oncraft.engine

/**
 * Invalid plugin graph, duplicate id, or use of a finished [EngineContext].
 *
 * The message is expected to name the offending plugin/system id so a broken
 * composition fails fast with an actionable diagnostic.
 */
class EngineConfigurationException(message: String) : IllegalStateException(message)

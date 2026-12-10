package org.oncraft.net.prediction

/**
 * Client-facing name for [PredictionEngine].
 *
 * The engine is transport-agnostic; callers that think in terms of a network client may use this
 * alias without adding a second implementation.
 */
typealias PredictionClient = PredictionEngine

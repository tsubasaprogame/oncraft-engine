package org.oncraft.net

/**
 * Version constants for the transport-agnostic network protocol.
 *
 * [CURRENT_VERSION] versions the JSON envelope schema, while [PROTOCOL_VERSION] is the
 * application-level version exchanged by [ClientHello.protocolVersion] during the handshake.
 * They are separate on purpose: a future envelope change does not have to change gameplay
 * compatibility rules, and vice versa.
 */
object NetProtocol {
    /** The only envelope schema version this module writes and reads. */
    const val CURRENT_VERSION: Int = 1

    /** Protocol version advertised during the handshake. */
    const val PROTOCOL_VERSION: Int = 1
}

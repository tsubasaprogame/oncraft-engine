package org.oncraft.render.schema.v2

/**
 * Small compatibility layer for proto3 defaults that cannot be expressed in
 * the IDL. This is hand-written, not generated; it is part of the standalone
 * prototype and is not wired into :render-api.
 */

const val RENDER_SCHEMA_VERSION: Int = 2

/** Writers must set 2; readers treat absent (0) as the current version. */
fun schemaVersionOrDefault(value: Int): Int =
    if (value == 0) RENDER_SCHEMA_VERSION else value

/** v1 defaults `RenderChoice.enabled` to true; proto3 has presence instead. */
fun RenderChoice.enabledOrDefault(): Boolean =
    if (hasEnabled()) enabled else true

fun RenderSnapshot.messageType(): RenderMessageType =
    if (hasType()) type else RenderMessageType.SNAPSHOT

fun RenderCommand.messageType(): RenderMessageType =
    if (hasType()) type else RenderMessageType.COMMAND

fun CommandAck.messageType(): RenderMessageType =
    if (hasType()) type else RenderMessageType.COMMAND_ACK

fun RenderProtocolError.messageType(): RenderMessageType =
    if (hasType()) type else RenderMessageType.PROTOCOL_ERROR

fun RenderSnapshotDelta.messageType(): RenderMessageType =
    if (hasType()) type else RenderMessageType.SNAPSHOT_DELTA

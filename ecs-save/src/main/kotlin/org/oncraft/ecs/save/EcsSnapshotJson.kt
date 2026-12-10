package org.oncraft.ecs.save

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule

/**
 * Shared canonical Jackson configuration for ECS snapshots and generic codecs.
 *
 * The mapper:
 * - registers the Kotlin module for data classes and defaults;
 * - ignores unknown fields (additive evolution);
 * - sorts map entries by key and omits nulls;
 * - does **not** indent, so [EcsSnapshotCodec.saveToString] is compact.
 *
 * Array order is never normalized by Jackson; [EcsSnapshotCodec] sorts entity,
 * component-key and entry arrays before writing.
 */
object EcsSnapshotJson {
    val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
}

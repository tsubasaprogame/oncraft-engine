package org.oncraft.ai.openai

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper

/**
 * Internal Jackson codec for provider JSON.
 *
 * Only tree nodes are built and read, so no Kotlin reflection module or provider-specific DTOs
 * are needed. Key order is controlled explicitly by the request encoder.
 */
internal object OpenAiJson {
    val mapper: ObjectMapper = ObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)
}

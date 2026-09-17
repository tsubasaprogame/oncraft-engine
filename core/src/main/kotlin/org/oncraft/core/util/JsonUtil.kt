package org.oncraft.core.util

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.module.kotlin.KotlinModule
import com.fasterxml.jackson.module.kotlin.readValue

object JsonUtil {

    private val baseMapper: ObjectMapper = ObjectMapper()
        .registerModule(
            KotlinModule.Builder().build()
        )
        .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    val prettyMapper: ObjectMapper = baseMapper
        .configure(SerializationFeature.INDENT_OUTPUT, true)

    fun toJson(value: Any): String = baseMapper.writeValueAsString(value)

    fun toJsonPretty(value: Any): String = prettyMapper.writeValueAsString(value)

    fun <T : Any> fromJson(json: String, clazz: kotlin.reflect.KClass<T>): T =
        baseMapper.readValue(json, clazz.java)

    inline fun <reified T : Any> fromJson(json: String): T = fromJson(json, T::class)
}

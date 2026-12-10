package org.oncraft.engine

import java.util.Collections
import kotlin.reflect.KClass

/**
 * Type-safe identity of an engine service.
 *
 * The unqualified form is keyed by the Kotlin class of the service type:
 * `ServiceKey.of<Renderer>()`. JVM generics are erased, so two services such as
 * `List<Ship>` and `List<Station>` share the same [type]. Use [named] with a
 * non-blank qualifier for those cases.
 *
 * Keys are values: two keys with the same [type] and [qualifier] identify the
 * same service.
 */
class ServiceKey<T : Any> internal constructor(
    val type: KClass<T>,
    val qualifier: String,
) {
    override fun equals(other: Any?): Boolean =
        other is ServiceKey<*> && type == other.type && qualifier == other.qualifier

    override fun hashCode(): Int = 31 * type.hashCode() + qualifier.hashCode()

    override fun toString(): String {
        val typeName = type.java.name
        return if (qualifier.isEmpty()) typeName else "$typeName#$qualifier"
    }

    companion object {
        /** Unqualified key for [T]. */
        inline fun <reified T : Any> of(): ServiceKey<T> = of(T::class)

        /** Unqualified key for an explicit [type]. */
        fun <T : Any> of(type: KClass<T>): ServiceKey<T> = ServiceKey(type, "")

        /** Named key for [T]; separates services that share an erased type. */
        inline fun <reified T : Any> named(qualifier: String): ServiceKey<T> =
            named(T::class, qualifier)

        /**
         * Named key for an explicit [type].
         *
         * @throws EngineConfigurationException when [qualifier] is blank.
         */
        fun <T : Any> named(type: KClass<T>, qualifier: String): ServiceKey<T> {
            if (qualifier.isBlank()) {
                throw EngineConfigurationException("Service key qualifier must not be blank")
            }
            return ServiceKey(type, qualifier)
        }
    }
}

/**
 * Build-scoped service storage. Mutable only while [EngineApp.Builder] installs
 * plugins; [EngineApp] keeps the [snapshot].
 */
internal class ServiceStore {
    private val values = LinkedHashMap<ServiceKey<*>, Any>()

    fun put(key: ServiceKey<*>, service: Any) {
        if (values.containsKey(key)) {
            throw EngineConfigurationException("Duplicate service provider for key '$key'")
        }
        values[key] = service
    }

    fun get(key: ServiceKey<*>): Any? = values[key]

    /** Read-only copy in installation order. */
    fun snapshot(): Map<ServiceKey<*>, Any> =
        Collections.unmodifiableMap(LinkedHashMap(values))
}

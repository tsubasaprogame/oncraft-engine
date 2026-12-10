package org.oncraft.ecs

import kotlin.reflect.KClass

/**
 * Type-safe identity of a component in an [EcsWorld].
 *
 * The unqualified form is keyed by the Kotlin class of the component:
 * `ComponentKey.of<Position>()`. JVM generics are erased, so two components
 * such as `List<Ship>` and `List<Station>` share the same [type]. Use
 * [named] with a non-blank qualifier for those cases, or for several
 * independent components of the same class.
 *
 * Keys are values: two keys with the same [type] and [qualifier] address the
 * same component slot. The world stores components by key, so a duplicate
 * registration of the same key is impossible by construction.
 */
class ComponentKey<T : Any> internal constructor(
    val type: KClass<T>,
    val qualifier: String,
) {
    /** Stable diagnostic name: binary class name, plus `#qualifier` when named. */
    val name: String
        get() {
            val typeName = type.java.name
            return if (qualifier.isEmpty()) typeName else "$typeName#$qualifier"
        }

    override fun equals(other: Any?): Boolean =
        other is ComponentKey<*> && type == other.type && qualifier == other.qualifier

    override fun hashCode(): Int = 31 * type.hashCode() + qualifier.hashCode()

    override fun toString(): String = name

    companion object {
        /** Unqualified key for [T]. */
        inline fun <reified T : Any> of(): ComponentKey<T> = of(T::class)

        /** Unqualified key for an explicit [type]. */
        fun <T : Any> of(type: KClass<T>): ComponentKey<T> = ComponentKey(type, "")

        /** Named key for [T]; separates components that share an erased type. */
        inline fun <reified T : Any> named(qualifier: String): ComponentKey<T> =
            named(T::class, qualifier)

        /**
         * Named key for an explicit [type].
         *
         * @throws EcsException with [EcsErrorCode.INVALID_COMPONENT] when
         *   [qualifier] is blank.
         */
        fun <T : Any> named(type: KClass<T>, qualifier: String): ComponentKey<T> {
            if (qualifier.isBlank()) {
                throw EcsException(
                    EcsErrorCode.INVALID_COMPONENT,
                    "Component key qualifier must not be blank",
                )
            }
            return ComponentKey(type, qualifier)
        }
    }
}

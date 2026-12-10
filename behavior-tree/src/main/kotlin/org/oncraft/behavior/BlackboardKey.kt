package org.oncraft.behavior

import kotlin.reflect.KClass

/**
 * Type-safe identity of a blackboard value.
 *
 * The unqualified form is keyed by the Kotlin class of the value: `BlackboardKey.of<Int>()`.
 * JVM generics are erased, so `List<Enemy>` and `List<Ally>` share the same [type]. Use [named]
 * with a non-blank qualifier for those cases, or for several independent values of the same class.
 *
 * Keys are values: two keys with the same [type] and [qualifier] address the same slot. The
 * blackboard stores values by key name, so a duplicate registration of the same key is impossible
 * by construction.
 */
class BlackboardKey<T : Any> internal constructor(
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
        other is BlackboardKey<*> && type == other.type && qualifier == other.qualifier

    override fun hashCode(): Int = 31 * type.hashCode() + qualifier.hashCode()

    override fun toString(): String = name

    companion object {
        /** Unqualified key for [T]. */
        inline fun <reified T : Any> of(): BlackboardKey<T> = of(T::class)

        /** Unqualified key for an explicit [type]. */
        fun <T : Any> of(type: KClass<T>): BlackboardKey<T> = BlackboardKey(type, "")

        /** Named key for [T]; separates values that share an erased type. */
        inline fun <reified T : Any> named(qualifier: String): BlackboardKey<T> =
            named(T::class, qualifier)

        /**
         * Named key for an explicit [type].
         *
         * @throws BehaviorException with [BehaviorErrorCode.INVALID_BLACKBOARD] when [qualifier] is
         *   blank.
         */
        fun <T : Any> named(type: KClass<T>, qualifier: String): BlackboardKey<T> {
            if (qualifier.isBlank()) {
                throw BehaviorException(
                    BehaviorErrorCode.INVALID_BLACKBOARD,
                    "Blackboard key qualifier must not be blank",
                )
            }
            return BlackboardKey(type, qualifier)
        }
    }
}

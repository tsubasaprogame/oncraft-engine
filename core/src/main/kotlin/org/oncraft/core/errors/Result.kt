package org.oncraft.core.errors

sealed interface Result<out T> {
    data class Success<T>(val value: T) : Result<T>
    data class Failure(val error: Throwable) : Result<Nothing>

    fun isSuccess(): Boolean = this is Result.Success
    fun isFailure(): Boolean = this is Result.Failure

    fun getOrNull(): T? = when (this) {
        is Result.Success -> value
        is Result.Failure -> null
    }

    fun getOrThrow(): T = when (this) {
        is Result.Success -> value
        is Result.Failure -> throw error
    }

    fun <R> map(transform: (T) -> R): Result<R> = when (this) {
        is Result.Success -> Result.Success(transform(value))
        is Result.Failure -> this as Result.Failure
    }
}

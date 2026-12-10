package org.oncraft.net

import org.oncraft.core.errors.Result
import java.security.MessageDigest

/**
 * Application-layer shared-secret authentication helpers.
 *
 * The token is carried by an additive [ClientHello.authToken] field. A host that configures a
 * token requires it on every hello; a missing token fails with [NetErrorCode.AUTH_REQUIRED] and
 * a wrong token fails with [NetErrorCode.AUTH_FAILED]. Comparison hashes both values with SHA-256
 * and uses [MessageDigest.isEqual], so it never returns early on the first differing byte and
 * does not leak the token length through timing.
 *
 * This is a shared secret, not a password store: it authenticates peers that already agreed on
 * the same value out of band. Tokens are bounded and must not contain ISO control characters, so
 * they cannot be used to inject log lines. No helper in this object logs or includes the token in
 * an exception message.
 */
object NetAuth {
    /** Maximum accepted token length in UTF-16 code units. */
    const val MAX_TOKEN_LENGTH: Int = 512

    /** Validates an optional wire token. `null` means "no token was sent". */
    fun validateToken(token: String?): Result<Unit> {
        if (token == null) return Result.Success(Unit)
        if (token.length > MAX_TOKEN_LENGTH) {
            return failure(
                "Authentication token is ${token.length} characters, limit is $MAX_TOKEN_LENGTH",
            )
        }
        if (token.any { it.isISOControl() }) {
            return failure("Authentication token must not contain control characters")
        }
        return Result.Success(Unit)
    }

    /** Validates a token that the local configuration requires. */
    fun validateRequiredToken(token: String?): Result<Unit> {
        if (token.isNullOrBlank()) {
            return failure("Authentication token must not be blank")
        }
        return validateToken(token)
    }

    /**
     * Constant-time comparison of an expected token and a token received from a peer.
     * A missing peer token never matches.
     */
    fun matches(expected: String, provided: String?): Boolean {
        if (provided == null) return false
        val expectedDigest = sha256(expected)
        val providedDigest = sha256(provided)
        return MessageDigest.isEqual(expectedDigest, providedDigest)
    }

    private fun sha256(value: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))

    private fun failure(message: String): Result.Failure =
        Result.Failure(NetProtocolException(NetErrorCode.INVALID_FIELD, message))
}

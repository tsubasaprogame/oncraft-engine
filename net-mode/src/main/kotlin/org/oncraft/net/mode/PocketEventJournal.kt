package org.oncraft.net.mode

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/** Source/visibility scope for a staged pocket event. */
enum class PocketEventScope {
    /** Visible only to the source pocket owner-read. */
    LOCAL_POCKET,
    /** Explicitly campaign-global visibility (still sourced from a pocket step). */
    CAMPAIGN,
}

/** Runtime-staged draft. Payload is opaque/bounded and engine-neutral. */
data class PocketEventDraft(
    val eventId: String,
    val type: String,
    val payload: String = "",
    val scope: PocketEventScope = PocketEventScope.LOCAL_POCKET,
)

/** Committed authoritative journal envelope. */
data class PocketEventEnvelope(
    val sequence: Long,
    val hostTick: Long,
    val sourcePocketId: String,
    val localTick: Long,
    val eventId: String,
    val type: String,
    val payload: String,
    val scope: PocketEventScope,
)

/** Owner-read cursor result. Gap means requested cursor was before retained window. */
data class PocketEventPage(
    val nextSequence: Long,
    val gap: Boolean,
    val oldestRetainedSequence: Long?,
    val events: List<PocketEventEnvelope>,
)

/**
 * Bounded authoritative in-memory journal.
 *
 * Dedup/validation is only against retained window + current staged batch.
 * No durable exactly-once guarantee.
 */
internal class PocketEventJournal(
    val maxRetained: Int = 256,
    val maxPayloadChars: Int = 512,
    val maxEventsPerStep: Int = 16,
) {
    init { require(maxRetained in 1..4096 && maxPayloadChars in 1..16384 && maxEventsPerStep in 1..256) }
    private val retained = ArrayDeque<PocketEventEnvelope>()
    private val retainedIds = linkedSetOf<String>()
    private var nextSequence: Long = 1L

    fun oldestRetainedSequence(): Long? = retained.firstOrNull()?.sequence
    fun latestSequence(): Long = nextSequence - 1L

    fun validateDraft(draft: PocketEventDraft, stagedIds: Set<String>): Result<Unit> {
        if (draft.eventId.isBlank() || draft.eventId.length>128) return err("eventId must not be blank")
        if (draft.type.isBlank() || draft.type.length>128) return err("type must not be blank")
        if (draft.payload.length > maxPayloadChars) return err("payload exceeds maxPayloadChars=$maxPayloadChars")
        if (draft.eventId in stagedIds) return err("duplicate eventId in staged batch: ${draft.eventId}")
        if (draft.eventId in retainedIds) return err("duplicate eventId in retained journal: ${draft.eventId}")
        return Result.Success(Unit)
    }

    fun commitDrafts(hostTick: Long,pocketId: String,localTick: Long,drafts: List<PocketEventDraft>) {
        for(draft in drafts) {
            if(draft.eventId in retainedIds) continue
            val event=PocketEventEnvelope(nextSequence++,hostTick,pocketId,localTick,draft.eventId,draft.type,draft.payload,draft.scope)
            retained.addLast(event);retainedIds.add(event.eventId)
            while(retained.size>maxRetained){val removed=retained.removeFirst();retainedIds.remove(removed.eventId)}
        }
    }
    fun read(cursor: Long, limit: Int, pocketId: String?): PocketEventPage {
        val safeLimit = limit.coerceIn(0, maxRetained)
        val oldest = oldestRetainedSequence()
        val effectiveCursor = when {
            oldest == null -> maxOf(1L, cursor)
            cursor < oldest -> oldest
            else -> maxOf(1L, cursor)
        }
        val gap = oldest != null && maxOf(1L,cursor) < oldest
        val filtered = retained.asSequence()
            .filter { it.sequence >= effectiveCursor }
            .filter { envelope ->
                when (pocketId) {
                    null -> envelope.scope == PocketEventScope.CAMPAIGN
                    else -> envelope.sourcePocketId == pocketId || envelope.scope == PocketEventScope.CAMPAIGN
                }
            }
            .take(safeLimit)
            .toList()
        val next = if(safeLimit==0) effectiveCursor else if(filtered.size<safeLimit) maxOf(effectiveCursor,nextSequence) else filtered.last().sequence+1L
        return PocketEventPage(
            nextSequence = next,
            gap = gap,
            oldestRetainedSequence = oldest,
            events = filtered,
        )
    }


    private fun err(message: String): Result.Failure = Result.Failure(OnCraftError.ValidationError(message))
}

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

    /** Immutable snapshot copy for checkpoint capture. */
    fun snapshotRetained(): List<PocketEventEnvelope> = retained.toList()
    fun nextSequenceValue(): Long = nextSequence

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

    internal companion object {
        /**
         * Restores a journal from validated checkpoint state. Atomic: validates before mutation.
         * Retained entries must be contiguous and end at nextSequence-1; nextSequence==1 when empty.
         */
        fun restored(
            nextSequence: Long,
            retained: List<PocketEventEnvelope>,
            maxRetained: Int = 256,
            maxPayloadChars: Int = 512,
            maxEventsPerStep: Int = 16,
        ): Result<PocketEventJournal> {
            if (maxRetained !in 1..4096 || maxPayloadChars !in 1..16384 || maxEventsPerStep !in 1..256) {
                return Result.Failure(OnCraftError.ValidationError("invalid journal bounds"))
            }
            if (nextSequence < 1L || nextSequence == Long.MAX_VALUE) return Result.Failure(OnCraftError.ValidationError("invalid nextSequence"))
            if (retained.size > maxRetained) return Result.Failure(OnCraftError.ValidationError("retained exceeds maxRetained"))
            if (retained.isEmpty()) {
                if (nextSequence != 1L) return Result.Failure(OnCraftError.ValidationError("empty journal requires nextSequence == 1"))
            } else {
                val expectedFirst = nextSequence - retained.size.toLong()
                if (expectedFirst < 1L) return Result.Failure(OnCraftError.ValidationError("journal sequence window invalid"))
                val seen = HashSet<String>(retained.size)
                var prevSeq: Long? = null
                var prevTick = -1L
                for (e in retained) {
                    if(e.hostTick < 0 || e.hostTick < prevTick || e.localTick < 0 || e.localTick > e.hostTick ||
                        e.sourcePocketId.isBlank() || e.sourcePocketId != e.sourcePocketId.trim() || e.sourcePocketId.length > 256 ||
                        e.eventId.isBlank() || e.eventId.length>128 || e.type.isBlank() || e.type.length>128 || e.payload.length>maxPayloadChars)
                        return Result.Failure(OnCraftError.ValidationError("invalid retained event"))
                    prevTick=e.hostTick
                    val expected = if (prevSeq == null) expectedFirst else prevSeq + 1L
                    if (e.sequence != expected) return Result.Failure(OnCraftError.ValidationError("journal sequences must be contiguous"))
                    if (!seen.add(e.eventId)) return Result.Failure(OnCraftError.ValidationError("duplicate journal eventId '${e.eventId}'"))
                    prevSeq = e.sequence
                }
                if (prevSeq != nextSequence - 1L) return Result.Failure(OnCraftError.ValidationError("journal must end at nextSequence-1"))
            }
            val journal = PocketEventJournal(maxRetained = maxRetained, maxPayloadChars = maxPayloadChars, maxEventsPerStep = maxEventsPerStep)
            for (e in retained) {
                journal.retained.addLast(e)
                journal.retainedIds.add(e.eventId)
            }
            journal.nextSequence = nextSequence
            return Result.Success(journal)
        }
    }
}

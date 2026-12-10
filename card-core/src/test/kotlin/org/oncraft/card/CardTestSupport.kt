package org.oncraft.card

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal fun assertCardError(code: CardErrorCode, block: () -> Unit) {
    val error = assertFailsWith<CardException> { block() }
    assertEquals(code, error.code, error.message)
}

internal fun definition(name: String): CardDefinition =
    CardDefinition(CardDefinitionId(name), name)

internal fun CardTable.addNames(
    player: String,
    names: List<String>,
    zone: ZoneId = ZoneId.LIBRARY,
): List<CardInstanceId> =
    addDeck(
        player = player,
        definitions = names.map { definition(it) },
        policy = DuplicatePolicy.ALLOW_COPIES,
        zone = zone,
        position = CardPosition.BOTTOM,
    )

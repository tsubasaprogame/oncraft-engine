package org.oncraft.template.model

import com.fasterxml.jackson.annotation.JsonSubTypes
import com.fasterxml.jackson.annotation.JsonTypeInfo

@JsonTypeInfo(
    use = JsonTypeInfo.Id.NAME,
    include = JsonTypeInfo.As.PROPERTY,
    property = "kind"
)
@JsonSubTypes(
    JsonSubTypes.Type(value = ItemTemplate::class, name = "item"),
    JsonSubTypes.Type(value = ShipTemplate::class, name = "ship"),
    JsonSubTypes.Type(value = CharacterTemplate::class, name = "character"),
    JsonSubTypes.Type(value = NpcTemplate::class, name = "npc")
)
sealed interface Template {
    val id: String
    val name: String
    val description: String
}

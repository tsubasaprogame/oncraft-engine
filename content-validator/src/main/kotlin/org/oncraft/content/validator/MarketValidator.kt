package org.oncraft.content.validator

/**
 * Согласованность рынка с реальным контентом.
 *
 * ## Зачем
 *
 * `MarketOffer.templateId` — это строка. Опечатка в ней не падает
 * и не пишет в лог: полка просто окажется пустой, а игрок решит,
 * что «на этой станции нечего купить».
 *
 * ## Откуда берутся id
 *
 * Рынок ссылается на **три** разных источника: модули
 * (`content/modules`), корпуса (`content/hulls`) и товары
 * (`content/items`). Проверять только по модулям нельзя — на живом
 * контенте это даёт тринадцать ложных срабатываний.
 *
 * ## Почему ERROR
 *
 * Битый `templateId` — гарантированно невидимый товар. В отличие от
 * выключенной механики, здесь автор точно имел в виду конкретный
 * предмет и просто ошибся буквой.
 *
 * ## Почему вход — строки, а не реестры
 *
 * `:content-validator` не зависит от `:app`, где живут реестры рынка.
 * Тянуть зависимость ради одной проверки — перевернуть слои. Поэтому
 * валидатор принимает готовый список офферов: его может собрать любой
 * вызывающий слой.
 */
object MarketValidator {

    /** Минимальные данные оффера, нужные для проверки. */
    data class OfferRef(
        val facilityId: String,
        val tabId: String,
        val templateId: String?,
    )

    /**
     * Проверить, что каждый оффер рынка ссылается на существующий шаблон.
     *
     * @param offers все офферы всех рынков
     * @param knownIds известные id — модули, корпуса, товары
     */
    fun validate(
        offers: List<OfferRef>,
        knownIds: Set<String>,
    ): List<ValidationIssue> {
        if (knownIds.isEmpty()) {
            // Пустой список — не «всё в порядке», а не собранные данные.
            // Иначе тест с пустым входом молча зелёный.
            return listOf(
                ValidationIssue(
                    severity = Severity.WARNING,
                    source = "markets",
                    field = "knownIds",
                    value = "",
                    message = "Market validation skipped: no known template ids provided",
                ),
            )
        }

        return offers.mapNotNull { offer ->
            val id = offer.templateId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            if (id in knownIds) return@mapNotNull null
            ValidationIssue(
                severity = Severity.ERROR,
                source = "markets/${offer.facilityId}",
                field = "tabs[${offer.tabId}].offers[].templateId",
                value = id,
                message = "Market '${offer.facilityId}' tab '${offer.tabId}': " +
                    "offer references unknown templateId '$id'",
            )
        }
    }
}

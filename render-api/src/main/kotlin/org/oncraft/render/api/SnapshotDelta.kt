package org.oncraft.render.api

/**
 * Строит [RenderSnapshotDelta] между двумя последовательными снапшотами.
 *
 * ## Почему отдельный класс, а не метод маппера
 *
 * Дельта — это чистая функция `(previous, current) -> delta | null`.
 * Её надо проверять без сокета, без сессии и без GPU, поэтому она живёт
 * в `:render-api` рядом с самим контрактом, а не в мосте.
 *
 * ## Когда дельта не строится
 *
 * Возвращается `null`, и вызывающий обязан отправить полный снапшот, если:
 * - предыдущего снапшота нет (первый кадр после подключения);
 * - сменилась система;
 * - сменилась фаза мира (`PLANNING` / `RESOLVING`) — клиент переключает
 *   режим отрисовки и ожидает согласованный кадр;
 * - дельта не меньше полного снапшота по числу изменённых кораблей
 *   ([maxChangedRatio]).
 *
 * Последнее правило важное: на сцене из трёх кораблей дельта бесполезна,
 * и отправлять её — только тратить байты и создавать лишнюю ветку на клиенте.
 *
 * ## Что не входит в дельту
 *
 * Небесные тела и jump points движутся детерминированно от `tick`, поэтому
 * клиент считает их сам; полный список приходит только в полном снапшоте.
 * Модель корабля, модули и оружие меняются только при смене лоадаута —
 * это событие, а не тик, и такие изменения приходят полным снапшотом.
 *
 * @param maxChangedRatio доля изменившихся кораблей, выше которой дешевле
 *   отправить полный снапшот. `0.5` — дельта выгодна, пока меняется меньше
 *   половины кораблей.
 */
class SnapshotDeltaBuilder(
    private val maxChangedRatio: Double = DEFAULT_MAX_CHANGED_RATIO,
) {

    private var previous: RenderSnapshot? = null
    private var previousSequence: Long? = null

    /**
     * Запомнить полный снапшот как базу для следующих дельт.
     * Вызывается ровно тогда, когда полный снапшот реально ушёл клиенту.
     */
    fun rememberFull(snapshot: RenderSnapshot) {
        previous = snapshot
        previousSequence = snapshot.sequence
    }

    /** Сбросить базу — следующий вызов [build] вернёт `null`. */
    fun reset() {
        previous = null
        previousSequence = null
    }

    /** Полный снапшот, от которого сейчас считаются дельты. */
    fun base(): RenderSnapshot? = previous

    /**
     * Построить дельту `previous -> current`.
     *
     * @return дельта или `null`, если нужен полный снапшот.
     */
    fun build(current: RenderSnapshot): RenderSnapshotDelta? {
        val base = previous ?: return null
        val baseSeq = previousSequence ?: return null

        if (base.systemId != current.systemId) return null
        if (base.worldPhase != current.worldPhase) return null
        // Сущности и камера приходят только полным снапшотом: дельта не несёт
        // этого канала. Любое изменение обязано поднять полный кадр, иначе
        // клиент навсегда покажет устаревшую сцену.
        if (base.entities != current.entities) return null
        if (base.camera != current.camera) return null
        // Гоночный HUD тоже приходит только полным снапшотом: устаревшие
        // скорость/круг/время хуже, чем лишний полный кадр.
        if (base.raceHud != current.raceHud) return null
        // RPG HUD (vitals, compass, quest, banner) is likewise full-frame only.
        if (base.rpgHud != current.rpgHud) return null
        // IRON YARD HUD and scene channel are not carried by RenderSnapshotDelta
        // either. Without these checks a session with constant camera and empty
        // ships would emit empty skip deltas and never deliver HUD/scene updates.
        if (base.ironYardHud != current.ironYardHud) return null
        if (base.ironYardScene != current.ironYardScene) return null
        // Полный снапшот с тем же sequence — повтор; дельты не будет.
        if (base.sequence == current.sequence) return null

        val baseShips = base.ships.associateBy { it.id }
        val currentShips = current.ships.associateBy { it.id }

        val removed = baseShips.keys.filter { it !in currentShips }
        val added = currentShips.values.filter { it.id !in baseShips }

        val changed = currentShips.values.mapNotNull { ship ->
            val before = baseShips[ship.id] ?: return@mapNotNull null
            diffShip(before, ship)
        }

        // Дешевле отправить целиком: сцена маленькая либо изменилось почти всё.
        val considered = baseShips.size.coerceAtLeast(1)
        val touched = changed.size + added.size + removed.size
        if (considered > MIN_FULL_SHIP_COUNT && touched.toDouble() / considered > maxChangedRatio) {
            return null
        }
        // Маленькая сцена: полный снапшот меньше дельты по накладным расходам.
        if (currentShips.size < MIN_FULL_SHIP_COUNT && (touched > 0 || added.isNotEmpty())) {
            return null
        }

        val combatChanged = base.combat != current.combat
        val interactionChanged = base.interaction != current.interaction
        val locationChanged = base.location != current.location

        // Ничего не поменялось — дельту слать незачем, но и полный снапшот не нужен.
        // Возвращаем пустую дельту-«пропуск тика»: клиент просто ничего не делает.
        if (changed.isEmpty() && added.isEmpty() && removed.isEmpty() &&
            !combatChanged && !interactionChanged && !locationChanged
        ) {
            return RenderSnapshotDelta(
                sequence = current.sequence,
                baseSequence = baseSeq,
                tick = current.tick,
            )
        }

        return RenderSnapshotDelta(
            sequence = current.sequence,
            baseSequence = baseSeq,
            tick = current.tick,
            ships = changed,
            addedShips = added,
            removedShipIds = removed,
            combat = if (combatChanged) current.combat else null,
            clearsCombat = combatChanged && current.combat == null,
            location = if (locationChanged) current.location else null,
            interaction = if (interactionChanged) current.interaction else null,
            clearsInteraction = interactionChanged && current.interaction == null,
        )
    }

    /** Запомнить, что дельта ушла; база сдвигается на её последовательность. */
    fun commit(delta: RenderSnapshotDelta, current: RenderSnapshot) {
        // База остаётся полной: клиент применяет дельты поверх неё.
        // Обновляем и номер, и содержимое, чтобы следующая дельта считалась
        // от актуального состояния, а не от исходного кадра.
        previousSequence = current.sequence
        val base = previous ?: return
        // Материализуем изменения поверх базы. Внутренний `sequence`
        // остаётся НОМЕРОМ ОТПРАВЛЕННОГО ПОЛНОГО КАДРА: по нему клиент
        // проверяет `baseSequence`, и менять его здесь нельзя.
        val ships = base.ships.associateBy { it.id }.toMutableMap()
        delta.removedShipIds.forEach { ships.remove(it) }
        delta.addedShips.forEach { ships[it.id] = it }
        delta.ships.forEach { change ->
            ships[change.id]?.let { ships[change.id] = it.applyDelta(change) }
        }
        previous = base.copy(
            tick = current.tick,
            ships = ships.values.toList(),
            combat = if (delta.clearsCombat) null else delta.combat ?: base.combat,
            location = delta.location ?: base.location,
            interaction = if (delta.clearsInteraction) null else delta.interaction ?: base.interaction,
        )
    }

    private fun diffShip(before: RenderShip, after: RenderShip): RenderShipDelta? {
        val position = if (before.position != after.position) after.position else null
        val heading = if (before.heading != after.heading) after.heading else null
        val speed = if (before.speed != after.speed) after.speed else null
        val hull = if (before.hullHp != after.hullHp) after.hullHp else null
        val shield = if (before.shieldHp != after.shieldHp) after.shieldHp else null
        val autopilot = if (before.autopilotTarget != after.autopilotTarget) after.autopilotTarget else null
        val clearsAutopilot = before.autopilotTarget != null && after.autopilotTarget == null

        val unchanged = position == null && heading == null && speed == null &&
            hull == null && shield == null && autopilot == null && !clearsAutopilot
        if (unchanged) return null

        return RenderShipDelta(
            id = after.id,
            position = position,
            heading = heading,
            speed = speed,
            hullHp = hull,
            shieldHp = shield,
            autopilotTarget = autopilot,
            clearsAutopilot = clearsAutopilot,
        )
    }

    companion object {
        const val DEFAULT_MAX_CHANGED_RATIO: Double = 0.5

        /** Ниже этого числа кораблей полный снапшот дешевле любой дельты. */
        const val MIN_FULL_SHIP_COUNT: Int = 8
    }
}

/** Применить дельту к кораблю. Используется и клиентом, и [SnapshotDeltaBuilder.commit]. */
fun RenderShip.applyDelta(delta: RenderShipDelta): RenderShip = copy(
    position = delta.position ?: position,
    heading = delta.heading ?: heading,
    speed = delta.speed ?: speed,
    hullHp = delta.hullHp ?: hullHp,
    shieldHp = delta.shieldHp ?: shieldHp,
    autopilotTarget = if (delta.clearsAutopilot) null else delta.autopilotTarget ?: autopilotTarget,
)

/**
 * Применить дельту к полному снапшоту на стороне клиента.
 *
 * @return новый снапшот или `null`, если дельта не стыкуется с базой —
 *   тогда клиент обязан запросить полный снапшот.
 */
fun RenderSnapshot.applyDelta(delta: RenderSnapshotDelta): RenderSnapshot? {
    if (delta.baseSequence != sequence) return null

    val ships = ships.associateBy { it.id }.toMutableMap()
    delta.removedShipIds.forEach { ships.remove(it) }
    delta.addedShips.forEach { ships[it.id] = it }
    for (change in delta.ships) {
        val old = ships[change.id] ?: return null
        ships[change.id] = old.applyDelta(change)
    }

    return copy(
        sequence = delta.sequence,
        tick = delta.tick,
        ships = ships.values.toList(),
        combat = if (delta.clearsCombat) null else delta.combat ?: combat,
        location = delta.location ?: location,
        interaction = if (delta.clearsInteraction) null else delta.interaction ?: interaction,
    )
}

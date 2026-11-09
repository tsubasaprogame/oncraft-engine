import { useCallback, useEffect, useState } from 'react'
import { demoTargets } from '../../data/demo'
import type { Dispatch, RouteState, SpaceTarget } from '../../types'
import type { CommandLocalHandlers } from '../../ui/commands'

interface ContextActionsProps {
  target: SpaceTarget
  route: RouteState | null
  currentHull?: number
  dispatch: Dispatch
  registerLocal?: (handlers: CommandLocalHandlers) => void
  externalCommands?: boolean
}

export function ContextActions({
  target,
  route,
  currentHull = target.maxHull,
  dispatch,
  registerLocal,
  externalCommands = false,
}: ContextActionsProps) {
  const [confirmingRoute, setConfirmingRoute] = useState(false)
  const isPilot = target.targetType === 'ship' && currentHull > 0
  const isPort = target.targetType === 'planet' || target.targetType === 'station'
  const isJumpPoint = target.targetType === 'jump'
  const isActiveRoute = route?.targetId === target.id
  const hasArrived = isActiveRoute && route.daysRemaining === 0
  const routeTarget = demoTargets.find((item) => item.id === route?.targetId)
  const routeTargetName = route?.external ? route.targetId : routeTarget?.id === 'earth' ? 'Земле' : routeTarget?.name ?? route?.targetId

  const routeAction = useCallback(() => {
    if (isActiveRoute) dispatch({ type: 'route/clear' })
    else if (route) setConfirmingRoute(true)
    else dispatch({ type: 'route/set', targetId: target.id })
  }, [dispatch, isActiveRoute, route, target.id])
  const confirmRoute = useCallback(() => {
    dispatch({ type: 'route/set', targetId: target.id })
    setConfirmingRoute(false)
  }, [dispatch, target.id])
  const cancelRoute = useCallback(() => setConfirmingRoute(false), [])

  useEffect(() => {
    registerLocal?.({
      primary: routeAction,
      confirm: confirmRoute,
      cancel: cancelRoute,
      getSpaceContextSelection: () => ({ targetId: target.id, confirmingRoute }),
    })
  }, [cancelRoute, confirmRoute, confirmingRoute, registerLocal, routeAction, target.id])

  return (
    <div className="context-actions" aria-label={`Действия: ${target.name}`}>
      <button type="button" className="action-button" hidden={externalCommands} onClick={routeAction}>
        {isActiveRoute ? 'Отменить маршрут' : route ? 'Заменить маршрут' : 'Маршрут'}
      </button>

      {confirmingRoute && route && !isActiveRoute && (
        <div className="route-confirmation" role="group" aria-label="Замена маршрута">
          <span>{`Заменить маршрут к ${routeTargetName} на маршрут к ${target.name}?`}</span>
          <button type="button" className="primary-button" hidden={externalCommands} onClick={confirmRoute}>Подтвердить замену</button>
          <button type="button" className="action-button" hidden={externalCommands} onClick={cancelRoute}>Оставить маршрут</button>
        </div>
      )}

      {isPilot && (
        <>
          <button type="button" className="action-button" hidden={externalCommands} onClick={() => dispatch({ type: 'overlay/open', overlay: 'communication' })}>
            Связь T
          </button>
          <button type="button" className="action-button" hidden={externalCommands} onClick={() => dispatch({ type: 'overlay/open', overlay: 'scan' })}>
            Сканер I
          </button>
        </>
      )}

      {isPort && (
        <>
          <button type="button" className="action-button" hidden={externalCommands} onClick={() => dispatch({ type: 'overlay/open', overlay: 'prices' })}>
            Цены
          </button>
          {target.targetType === 'planet' && (hasArrived ? (
            <button type="button" className="primary-button" hidden={externalCommands} onClick={() => dispatch({ type: 'screen/land' })}>
              Сесть
            </button>
          ) : (
            <span className="route-requirement">
              {isActiveRoute ? `До посадки: ${route.daysRemaining} ход.` : 'Для посадки завершите маршрут к этой цели'}
            </span>
          ))}
        </>
      )}

      {isJumpPoint && (
        <>
          <span className="jump-destination">Назначение: {target.destinationSystem === 'vega' ? 'Вега' : target.destinationSystem}</span>
          {hasArrived && route.awaitingJump && (
            <button type="button" className="primary-button" hidden={externalCommands} onClick={() => dispatch({ type: 'jump/perform' })}>
              Прыжок
            </button>
          )}
        </>
      )}
    </div>
  )
}

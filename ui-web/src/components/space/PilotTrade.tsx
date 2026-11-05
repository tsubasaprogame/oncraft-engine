import type { Dispatch, GameState } from '../../types'
import type { CommandLocalHandlers } from '../../ui/commands'
import { CommodityMarket } from '../planet/CommodityMarket'

interface PilotTradeProps {
  state: GameState
  dispatch: Dispatch
  registerLocal?: (handlers: CommandLocalHandlers) => void
  externalCommands?: boolean
}

export function PilotTrade({ state, dispatch, registerLocal, externalCommands = false }: PilotTradeProps) {
  return <CommodityMarket
    state={state}
    dispatch={dispatch}
    compact
    title="Обмен товарами"
    counterparty="Мирка · нейтральный пилот"
    registerLocal={registerLocal}
    externalCommands={externalCommands}
  />
}

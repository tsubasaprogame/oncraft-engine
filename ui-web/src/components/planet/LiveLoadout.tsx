import type { Dispatch, GameState } from '../../types'
import { ShipLoadout } from './ShipLoadout'

export function LiveLoadout({ state, dispatch, externalCommands = true }: {
  state: GameState
  dispatch: Dispatch
  externalCommands?: boolean
}) {
  return <ShipLoadout state={state} dispatch={dispatch} externalCommands={externalCommands} />
}

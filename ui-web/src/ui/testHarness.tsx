import { useReducer, useState } from 'react'
import type { ReactNode } from 'react'
import { initialGameState } from '../data/demo'
import { gameReducer } from '../state/gameReducer'
import type { Dispatch } from '../types'
import { InterfaceProvider, useInterface } from './InterfaceContext'
import { LayoutEditor } from './LayoutEditor'
import { LayoutRenderer } from './LayoutRenderer'
import type { PanelContext } from './panels'
import type { InterfaceDocumentV1 } from './schema'

export interface InterfaceTestHarnessProps {
  initialDocument?: InterfaceDocumentV1
  initialState?: typeof initialGameState
  initialEditing?: boolean
  storage?: Storage
  dispatch?: Dispatch
  screenId?: string
  withEditor?: boolean
  children?: ReactNode | ((context: PanelContext) => ReactNode)
}

const createIsolatedStorage = (): Storage => {
  const values = new Map<string, string>()
  return {
    get length() { return values.size },
    clear: () => values.clear(),
    getItem: (key) => values.get(key) ?? null,
    key: (index) => [...values.keys()][index] ?? null,
    removeItem: (key) => values.delete(key),
    setItem: (key, value) => values.set(key, value),
  }
}

function HarnessShell({ context, screenId, withEditor, children }: {
  context: PanelContext
  screenId: string
  withEditor: boolean
  children: InterfaceTestHarnessProps['children']
}) {
  const { state, editing } = useInterface()
  return (
    <div
      className={`game-shell screen-${context.state.screen}`}
      data-testid="game-shell"
      data-theme={state.present.themeId}
      data-editing={editing}
      data-screen-id={screenId}
    >
      {withEditor && <LayoutEditor screenId={screenId} />}
      <main className="game-main">
        {children === undefined ? (
          <LayoutRenderer
            screenId={screenId}
            workspace={screenId === 'space' || screenId === 'planet' ? 'hud' : 'overlay'}
            context={context}
          />
        ) : typeof children === 'function' ? children(context) : children}
      </main>
    </div>
  )
}

/** Shared Tasks 2–6 harness: real layout provider and real game reducer/shell state. */
export function InterfaceTestHarness({
  initialDocument,
  initialState = initialGameState,
  initialEditing = false,
  storage,
  dispatch: dispatchOverride,
  screenId = 'space',
  withEditor = false,
  children,
}: InterfaceTestHarnessProps) {
  const [state, reducerDispatch] = useReducer(gameReducer, initialState)
  const [isolatedStorage] = useState(createIsolatedStorage)
  const [weaponsOpen, setWeaponsOpen] = useState(false)
  const [activeSlot, setActiveSlot] = useState(0)
  const dispatch = dispatchOverride ?? reducerDispatch
  const context: PanelContext = {
    state,
    dispatch,
    weaponsOpen,
    setWeaponsOpen,
    activeSlot,
    setActiveSlot,
    closeOverlay: () => dispatch({ type: 'overlay/close' }),
    local: {},
  }

  return (
    <InterfaceProvider initialDocument={initialDocument} initialEditing={initialEditing} storage={storage ?? isolatedStorage}>
      <HarnessShell context={context} screenId={screenId} withEditor={withEditor}>{children}</HarnessShell>
    </InterfaceProvider>
  )
}

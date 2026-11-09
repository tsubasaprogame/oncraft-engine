import { createContext, useCallback, useContext, useEffect, useMemo, useReducer, useRef, useState } from 'react'
import type { Dispatch, ReactNode } from 'react'
import { initialLayoutState, layoutReducer } from './layoutReducer'
import type { LayoutAction, LayoutState } from './layoutReducer'
import { loadLayout, saveLayout } from './persistence'
import { registryIds } from './registryIds'
import type { InterfaceDocumentV1 } from './schema'

export interface InterfaceContextValue {
  state: LayoutState
  dispatch: Dispatch<LayoutAction>
  editing: boolean
  selectedItemId: string | null
  startEdit: () => void
  finishEdit: () => void
  selectItem: (itemId: string | null) => void
}

export interface InterfaceProviderProps {
  children: ReactNode
  initialDocument?: InterfaceDocumentV1
  initialEditing?: boolean
  storage?: Storage
}

const InterfaceContext = createContext<InterfaceContextValue | null>(null)

const throwStorageUnavailable = (): never => {
  throw new Error('Storage is unavailable')
}

const unavailableStorage: Storage = {
  get length() { return throwStorageUnavailable() },
  clear: throwStorageUnavailable,
  getItem: throwStorageUnavailable,
  key: throwStorageUnavailable,
  removeItem: throwStorageUnavailable,
  setItem: throwStorageUnavailable,
}

const resolveStorage = (injected?: Storage): Storage => {
  if (injected) return injected
  try {
    return window.localStorage
  } catch {
    return unavailableStorage
  }
}

export function InterfaceProvider({ children, initialDocument, initialEditing = false, storage }: InterfaceProviderProps) {
  const [resolvedStorage] = useState(() => resolveStorage(storage))
  const [state, dispatch] = useReducer(
    layoutReducer,
    { initialDocument, initialEditing, storage: resolvedStorage },
    ({ initialDocument: document, initialEditing: editing, storage: initialStorage }): LayoutState => {
      const loaded = document ? { document, error: null } : loadLayout(initialStorage, registryIds)
      return {
        ...initialLayoutState,
        present: loaded.document,
        past: [],
        future: [],
        editing,
        selectedItemId: null,
        notice: loaded.error,
      }
    },
  )
  const initialDocumentRef = useRef(state.present)

  useEffect(() => {
    if (initialDocumentRef.current === state.present) return
    const timeout = window.setTimeout(() => {
      const result = saveLayout(resolvedStorage, state.present)
      if (result.error) dispatch({ type: 'persistence/error', error: result.error })
    }, 250)
    return () => window.clearTimeout(timeout)
  }, [state.present, resolvedStorage])

  const startEdit = useCallback(() => {
    if (!state.editing) dispatch({ type: 'editing/toggle' })
  }, [state.editing])
  const finishEdit = useCallback(() => {
    if (state.editing) dispatch({ type: 'editing/toggle' })
  }, [state.editing])
  const selectItem = useCallback((itemId: string | null) => {
    dispatch({ type: 'item/select', itemId })
  }, [])

  const value = useMemo<InterfaceContextValue>(() => ({
    state,
    dispatch,
    editing: state.editing,
    selectedItemId: state.selectedItemId,
    startEdit,
    finishEdit,
    selectItem,
  }), [state, startEdit, finishEdit, selectItem])

  return <InterfaceContext.Provider value={value}>{children}</InterfaceContext.Provider>
}

// The provider and its public hook intentionally share the brief-mandated module.
// eslint-disable-next-line react-refresh/only-export-components
export function useInterface(): InterfaceContextValue {
  const context = useContext(InterfaceContext)
  if (!context) throw new Error('useInterface must be used within InterfaceProvider')
  return context
}

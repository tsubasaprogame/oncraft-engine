import { useCallback, useEffect, useState } from 'react'
import type { Dispatch, GameState, OverlayId, PlanetMode } from '../../types'

export type NoteReference =
  | { kind: 'overlay'; id: Exclude<OverlayId, null> }
  | { kind: 'planetMode'; id: PlanetMode }
  | { kind: 'target'; id: string }
  | { kind: 'facility'; id: string }

export interface NoteItem {
  id: string
  title: string
  description: string
  reference: NoteReference
}

const STORAGE_KEY = 'oncraft-ui-notes:v1'

const isNote = (value: unknown): value is NoteItem => {
  if (!value || typeof value !== 'object') return false
  const note = value as Partial<NoteItem>
  return typeof note.id === 'string' && typeof note.title === 'string' && typeof note.description === 'string'
    && Boolean(note.reference && typeof note.reference.kind === 'string' && typeof note.reference.id === 'string')
}

const loadNotes = (): NoteItem[] => {
  try {
    const value: unknown = JSON.parse(window.localStorage.getItem(STORAGE_KEY) ?? '[]')
    return Array.isArray(value) ? value.filter(isNote) : []
  } catch {
    return []
  }
}

export function useNotes() {
  const [notes, setNotes] = useState<NoteItem[]>(loadNotes)
  useEffect(() => {
    try { window.localStorage.setItem(STORAGE_KEY, JSON.stringify(notes)) } catch { /* UI remains usable without storage */ }
  }, [notes])
  const addNote = useCallback((note: NoteItem) => {
    setNotes((current) => current.some((item) => item.id === note.id) ? current : [...current, note])
  }, [])
  const removeNote = useCallback((id: string) => {
    setNotes((current) => current.filter((note) => note.id !== id))
  }, [])
  return { notes, addNote, removeNote }
}

export function openReference(reference: NoteReference, state: GameState, dispatch: Dispatch) {
  if (reference.kind === 'overlay') dispatch({ type: 'overlay/open', overlay: reference.id })
  if (reference.kind === 'planetMode') {
    if (state.screen !== 'planet') {
      dispatch({ type: 'notice', message: 'Этот раздел доступен после посадки на планету' })
      return
    }
    dispatch({ type: 'planet/mode', mode: reference.id })
    dispatch({ type: 'overlay/close' })
  }
  if (reference.kind === 'target') {
    dispatch({ type: 'target/select', targetId: reference.id })
    dispatch({ type: 'overlay/close' })
  }
  if (reference.kind === 'facility') {
    if (state.screen !== 'planet') {
      dispatch({ type: 'notice', message: 'Заведение доступно после посадки на планету' })
      return
    }
    dispatch({ type: 'facility/enter', facilityId: reference.id })
    dispatch({ type: 'overlay/close' })
  }
}

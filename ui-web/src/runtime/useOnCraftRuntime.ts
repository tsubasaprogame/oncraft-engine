import { useCallback, useEffect, useRef, useState } from 'react'
import { initialGameState } from '../data/demo'
import { gameReducer } from '../state/gameReducer'
import type { Dispatch, GameAction, GameState } from '../types'
import { commandsForAction } from './commands'
import type { RuntimeServerEvent, RuntimeStatus } from './renderContract'
import { snapshotToGameState } from './snapshotMapper'

export interface OnCraftRuntime {
  state: GameState
  dispatch: Dispatch
  status: RuntimeStatus
  statusMessage: string
  live: boolean
}

const statusText: Record<RuntimeStatus, string> = {
  demo: 'Демо-режим · игровой мост не запрошен',
  connecting: 'Подключение к игровому миру…',
  connected: 'Подключено к игровому миру',
  disconnected: 'Игровой мост недоступен · демо-режим',
  error: 'Ошибка соединения · демо-режим',
}

const shouldConnect = () => {
  if (typeof window === 'undefined' || typeof WebSocket === 'undefined') return false
  const parameters = new URLSearchParams(window.location.search)
  return import.meta.env.VITE_ONCRAFT_LIVE === 'true'
    || parameters.get('runtime') === 'live'
    || window.location.port === '4780'
}

const socketUrl = () => {
  const configured = import.meta.env.VITE_ONCRAFT_WS_URL as string | undefined
  if (configured) return configured
  const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
  const host = import.meta.env.DEV && window.location.port !== '4780'
    ? `${window.location.hostname}:4780`
    : window.location.host
  return `${protocol}//${host}/ws`
}

export function useOnCraftRuntime(): OnCraftRuntime {
  const [connectOnMount] = useState(shouldConnect)
  const [state, setState] = useState<GameState>(initialGameState)
  const [status, setStatus] = useState<RuntimeStatus>(connectOnMount ? 'connecting' : 'demo')
  const [statusMessage, setStatusMessage] = useState(connectOnMount ? statusText.connecting : statusText.demo)
  const stateRef = useRef(state)
  const liveRef = useRef(false)
  const socketRef = useRef<WebSocket | null>(null)
  const commandSequence = useRef(0)

  const updateState = useCallback((update: (current: GameState) => GameState) => {
    const next = update(stateRef.current)
    stateRef.current = next
    setState(next)
  }, [])

  const showNotice = useCallback((message: string) => {
    updateState((current) => ({ ...current, notice: message }))
  }, [updateState])

  const dispatch = useCallback((action: GameAction) => {
    if (!liveRef.current) {
      updateState((current) => gameReducer(current, action))
      return
    }
    const plan = commandsForAction(action, stateRef.current, () => {
      commandSequence.current += 1
      return globalThis.crypto?.randomUUID?.() ?? `web-${Date.now()}-${commandSequence.current}`
    })
    if (plan.applyLocally) updateState((current) => gameReducer(current, action))
    if (plan.notice) showNotice(plan.notice)
    const socket = socketRef.current
    if (plan.commands.length && socket?.readyState === WebSocket.OPEN) {
      for (const command of plan.commands) socket.send(JSON.stringify(command))
    } else if (plan.commands.length) {
      showNotice('Команда не отправлена: соединение с игровым мостом закрыто')
    }
  }, [showNotice, updateState])

  useEffect(() => {
    if (!connectOnMount) return
    let disposed = false
    const socket = new WebSocket(socketUrl())
    socketRef.current = socket

    socket.onmessage = (event) => {
      if (disposed || typeof event.data !== 'string') return
      try {
        const envelope = JSON.parse(event.data) as RuntimeServerEvent
        if (envelope.channel === 'status') {
          liveRef.current = envelope.status === 'connected'
          setStatus(envelope.status)
          setStatusMessage(envelope.message ?? statusText[envelope.status])
          return
        }
        if (envelope.channel !== 'render') return
        const message = envelope.message
        if (message.type === 'SNAPSHOT') {
          if (message.schemaVersion !== 1) {
            showNotice(`Несовместимая схема снимка: ${message.schemaVersion}`)
            return
          }
          updateState((current) => snapshotToGameState(message, current))
        } else if (message.type === 'COMMAND_ACK' && !message.accepted) {
          showNotice(message.message ?? message.code ?? `Команда ${message.commandId} отклонена`)
        } else if (message.type === 'PROTOCOL_ERROR') {
          showNotice(`${message.code}: ${message.message}`)
        }
      } catch {
        showNotice('Получено некорректное сообщение игрового моста')
      }
    }
    socket.onerror = () => {
      if (disposed) return
      liveRef.current = false
      setStatus('error')
      setStatusMessage(statusText.error)
    }
    socket.onclose = () => {
      if (disposed) return
      liveRef.current = false
      setStatus('disconnected')
      setStatusMessage(statusText.disconnected)
    }

    return () => {
      disposed = true
      liveRef.current = false
      socketRef.current = null
      socket.close()
    }
  }, [connectOnMount, showNotice, updateState])

  return { state, dispatch, status, statusMessage, live: status === 'connected' && state.runtime === 'live' }
}

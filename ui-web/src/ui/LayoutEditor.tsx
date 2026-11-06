import { useEffect, useMemo, useRef, useState } from 'react'
import type { ChangeEvent } from 'react'
import { Overlay } from '../components/shared/Overlay'
import { commandRegistry } from './commands'
import { useInterface } from './InterfaceContext'
import { panelRegistry } from './panels'
import { parseLayout, serializeLayout } from './persistence'
import { getRegisteredMinimumSize } from './registryConstraints'
import { registryIds } from './registryIds'
import type { InterfaceDocumentV1, LayoutItem } from './schema'

interface LayoutEditorProps {
  screenId: string
}

type ResetScope = 'screen' | 'interface'

const movementByKey: Record<string, { x: number; y: number }> = {
  ArrowLeft: { x: -1, y: 0 },
  ArrowRight: { x: 1, y: 0 },
  ArrowUp: { x: 0, y: -1 },
  ArrowDown: { x: 0, y: 1 },
}

const isEditableTarget = (target: EventTarget | null) => (
  target instanceof HTMLElement
  && (target.isContentEditable || Boolean(target.closest('input, textarea, select, [contenteditable="true"]')))
)

const itemLabel = (item: LayoutItem) => {
  if (item.kind === 'panel') return panelRegistry[item.definitionId]?.label ?? item.definitionId
  return commandRegistry[item.definitionId as keyof typeof commandRegistry]?.label ?? item.definitionId
}

function SelectionInspector({ screenId, selected, items }: {
  screenId: string
  selected: LayoutItem
  items: readonly LayoutItem[]
}) {
  const { dispatch } = useInterface()
  const [moveOpen, setMoveOpen] = useState(false)
  const [resizeOpen, setResizeOpen] = useState(false)
  const [width, setWidth] = useState(selected.width)
  const [height, setHeight] = useState(selected.height)
  const compatiblePanels = selected.kind === 'command'
    ? items.filter((item) => item.kind === 'panel' && commandRegistry[selected.definitionId as keyof typeof commandRegistry]?.compatiblePanels.includes(item.definitionId))
    : []
  const minimum = getRegisteredMinimumSize(selected.kind, selected.definitionId)

  return (
    <section
      className="layout-inspector"
      aria-label={itemLabel(selected)}
      data-testid="selected-item"
      data-x={selected.x}
      data-y={selected.y}
      data-width={selected.width}
      data-height={selected.height}
    >
      <h2>{itemLabel(selected)}</h2>
      <p>Позиция: X {selected.x}, Y {selected.y}</p>
      <p>Размер: {selected.width} × {selected.height}</p>
      <div className="layout-inspector-actions">
        <button type="button" aria-expanded={moveOpen} onClick={() => setMoveOpen((open) => !open)}>Переместить</button>
        <button
          type="button"
          aria-expanded={resizeOpen}
          onClick={() => {
            setWidth(selected.width)
            setHeight(selected.height)
            setResizeOpen((open) => !open)
          }}
        >
          Изменить размер
        </button>
        <button type="button" onClick={() => dispatch({ type: 'item/hide', screenId, itemId: selected.id })}>Скрыть</button>
      </div>

      {moveOpen && (
        <div className="layout-move-controls" aria-label="Перемещение элемента">
          {Object.entries(movementByKey).map(([key, movement]) => {
            const direction = { ArrowLeft: 'влево', ArrowRight: 'вправо', ArrowUp: 'вверх', ArrowDown: 'вниз' }[key]
            return (
              <button
                key={key}
                type="button"
                aria-label={`Переместить ${direction}`}
                onClick={() => dispatch({
                  type: 'item/move',
                  push: true,
                  screenId,
                  itemId: selected.id,
                  x: selected.x + movement.x,
                  y: selected.y + movement.y,
                })}
              >
                {direction}
              </button>
            )
          })}
        </div>
      )}

      {resizeOpen && (
        <form
          className="layout-resize-controls"
          onSubmit={(event) => {
            event.preventDefault()
            dispatch({ type: 'item/resize', screenId, itemId: selected.id, width, height })
          }}
        >
          <label>Ширина<input aria-label="Ширина" type="number" min={minimum.minWidth} value={width} onChange={(event) => setWidth(Number(event.target.value))} /></label>
          <label>Высота<input aria-label="Высота" type="number" min={minimum.minHeight} value={height} onChange={(event) => setHeight(Number(event.target.value))} /></label>
          <button type="submit">Применить размер</button>
        </form>
      )}

      {selected.kind === 'command' && compatiblePanels.length > 0 && (
        <div className="layout-destinations" aria-label="Совместимые панели">
          <span>Совместимые панели</span>
          {compatiblePanels.map((panel) => (
            <button
              key={panel.id}
              type="button"
              onClick={() => dispatch({
                type: 'item/reparent',
                screenId,
                itemId: selected.id,
                parentId: panel.id,
                x: panel.x,
                y: panel.y,
              })}
            >
              Переместить в {itemLabel(panel)}
            </button>
          ))}
        </div>
      )}
    </section>
  )
}

export function LayoutEditor({ screenId }: LayoutEditorProps) {
  const { state, dispatch, editing, selectedItemId, startEdit, finishEdit, selectItem } = useInterface()
  const [query, setQuery] = useState('')
  const [resetScope, setResetScope] = useState<ResetScope | null>(null)
  const fileInputRef = useRef<HTMLInputElement>(null)
  const importRequestRef = useRef(0)
  const screen = state.present.screens[screenId]
  const items = useMemo(() => screen?.items ?? [], [screen])
  const selected = items.find((item) => item.id === selectedItemId) ?? null

  useEffect(() => {
    const onKeyDown = (event: KeyboardEvent) => {
      if (!editing || resetScope || event.defaultPrevented || isEditableTarget(event.target)) return
      if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 'z') {
        event.preventDefault()
        dispatch({ type: event.shiftKey ? 'history/redo' : 'history/undo' })
        return
      }
      const movement = movementByKey[event.key]
      if (!movement || !selected || event.ctrlKey || event.metaKey || event.altKey) return
      event.preventDefault()
      dispatch({
        type: 'item/move',
        push: true,
        screenId,
        itemId: selected.id,
        x: selected.x + movement.x,
        y: selected.y + movement.y,
      })
    }
    window.addEventListener('keydown', onKeyDown)
    return () => window.removeEventListener('keydown', onKeyDown)
  }, [dispatch, editing, resetScope, screenId, selected])

  useEffect(() => {
    if (!editing) importRequestRef.current += 1
  }, [editing])

  useEffect(() => () => {
    importRequestRef.current += 1
  }, [])

  if (!screen) return null

  const isHiddenByParent = (item: LayoutItem) => {
    let parentId = item.parentId
    while (parentId) {
      const parent = items.find((candidate) => candidate.id === parentId)
      if (!parent) return false
      if (parent.hidden) return true
      parentId = parent.parentId
    }
    return false
  }

  const normalizedQuery = query.trim().toLocaleLowerCase('ru')
  const libraryItems = items.filter((item) => itemLabel(item).toLocaleLowerCase('ru').includes(normalizedQuery))
  const hiddenCommandCount = items.filter((item) => item.kind === 'command' && item.hidden).length

  const confirmReset = () => {
    dispatch(resetScope === 'screen' ? { type: 'screen/reset', screenId } : { type: 'interface/reset' })
    setResetScope(null)
  }

  const exportLayout = () => {
    const url = URL.createObjectURL(new Blob([serializeLayout(state.present)], { type: 'application/json' }))
    const anchor = document.createElement('a')
    try {
      anchor.href = url
      anchor.download = 'oncraft-interface-v1.json'
      document.body.append(anchor)
      anchor.click()
    } finally {
      anchor.remove()
      URL.revokeObjectURL(url)
    }
  }

  const importLayout = async (event: ChangeEvent<HTMLInputElement>) => {
    const requestId = ++importRequestRef.current
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file) return
    try {
      const text = await file.text()
      if (requestId !== importRequestRef.current) return
      const result = parseLayout(text, registryIds)
      if (!result.success) {
        dispatch({ type: 'persistence/error', error: result.error })
        return
      }
      dispatch({ type: 'document/import', document: result.document })
    } catch {
      if (requestId === importRequestRef.current) {
        dispatch({ type: 'persistence/error', error: 'Не удалось прочитать файл интерфейса' })
      }
    }
  }

  return (
    <div className="layout-editor" data-ui-editing-control data-testid="layout-editor">
      <div className="layout-editor-toolbar" role="toolbar" aria-label="Редактирование интерфейса">
        {editing ? (
          <>
            <button type="button" onClick={finishEdit}>Готово</button>
            <button type="button" disabled={state.past.length === 0} onClick={() => dispatch({ type: 'history/undo' })}>Отменить</button>
            <button type="button" disabled={state.future.length === 0} onClick={() => dispatch({ type: 'history/redo' })}>Повторить</button>
            <label className="layout-theme-control">
              Тема интерфейса
              <select
                aria-label="Тема интерфейса"
                value={state.present.themeId}
                onChange={(event) => dispatch({ type: 'theme/set', themeId: event.target.value as InterfaceDocumentV1['themeId'] })}
              >
                <option value="tactical">Тактическая · зелёная</option>
                <option value="minimal">Минимальная</option>
              </select>
            </label>
            <input
              ref={fileInputRef}
              aria-label="Импорт интерфейса"
              type="file"
              accept="application/json,.json"
              onChange={importLayout}
              hidden
            />
            <button type="button" onClick={() => fileInputRef.current?.click()}>Импорт</button>
            <button type="button" onClick={exportLayout}>Экспорт</button>
            <button type="button" onClick={() => setResetScope('screen')}>Сбросить экран</button>
            <button type="button" onClick={() => setResetScope('interface')}>Сбросить интерфейс</button>
          </>
        ) : (
          <button type="button" onClick={startEdit}>Настроить интерфейс</button>
        )}
      </div>

      {editing && (
        <div className="layout-editor-workspace">
          <section className="layout-library" aria-label="Библиотека элементов">
            <label htmlFor={`layout-search-${screenId}`}>Поиск элементов</label>
            <input
              id={`layout-search-${screenId}`}
              type="search"
              aria-label="Поиск элементов"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
            />
            <button
              type="button"
              disabled={hiddenCommandCount === 0}
              onClick={() => dispatch({ type: 'commands/restore', screenId })}
            >
              Восстановить скрытые команды
            </button>
            <ul className="layout-library-list">
              {libraryItems.map((item) => {
                const label = itemLabel(item)
                const effectivelyHidden = item.hidden || isHiddenByParent(item)
                return (
                  <li key={item.id} data-item-id={item.id} data-hidden={effectivelyHidden}>
                    <span>{label}</span>
                    <span className="layout-library-status">{effectivelyHidden ? 'Скрыт' : 'Виден'}</span>
                    <button type="button" aria-label={`Выбрать ${label}`} onClick={() => selectItem(item.id)}>Выбрать</button>
                    {item.hidden && (
                      <button
                        type="button"
                        aria-label={`Восстановить ${label}`}
                        onClick={() => dispatch({ type: 'item/restore', screenId, itemId: item.id })}
                      >
                        Восстановить
                      </button>
                    )}
                  </li>
                )
              })}
            </ul>
          </section>

          {selected && <SelectionInspector key={selected.id} screenId={screenId} selected={selected} items={items} />}
          {state.notice && <p className="layout-editor-notice" role="alert">{state.notice}</p>}
        </div>
      )}

      {resetScope && (
        <Overlay title={resetScope === 'screen' ? 'Сброс экрана' : 'Сброс интерфейса'} onClose={() => setResetScope(null)}>
          <p>{resetScope === 'screen' ? 'Восстановить исходную раскладку только этого экрана?' : 'Восстановить полный исходный интерфейс и тактическую тему?'}</p>
          <div className="layout-reset-actions">
            <button type="button" onClick={confirmReset}>Подтвердить сброс</button>
            <button type="button" onClick={() => setResetScope(null)}>Отменить сброс</button>
          </div>
        </Overlay>
      )}
    </div>
  )
}

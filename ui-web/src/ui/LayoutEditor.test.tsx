import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useInterface } from './InterfaceContext'
import { LayoutRenderer } from './LayoutRenderer'
import { createDefaultInterfaceDocument } from './schema'
import type { InterfaceDocumentV1 } from './schema'
import { InterfaceTestHarness } from './testHarness'

afterEach(cleanup)

const screenItems = () => JSON.parse(
  screen.getByTestId('layout-space').getAttribute('data-layout') ?? '{}',
).items as InterfaceDocumentV1['screens'][string]['items']

const item = (id: string) => screenItems().find((candidate) => candidate.id === id)

function DocumentProbe() {
  const { state } = useInterface()
  return <div data-testid="document-probe" data-document={JSON.stringify(state.present)} />
}

const probedDocument = (): InterfaceDocumentV1 => JSON.parse(
  screen.getByTestId('document-probe').getAttribute('data-document') ?? '{}',
)

const renderProbedEditor = (initialDocument: InterfaceDocumentV1) => render(
  <InterfaceTestHarness initialEditing withEditor initialDocument={initialDocument} dispatch={vi.fn()} screenId="space">
    {(context) => <>
      <LayoutRenderer screenId="space" workspace="hud" context={context} />
      <DocumentProbe />
    </>}
  </InterfaceTestHarness>,
)

const searchAndSelect = async (user: ReturnType<typeof userEvent.setup>, label: string) => {
  const search = screen.getByRole('searchbox', { name: 'Поиск элементов' })
  await user.clear(search)
  await user.type(search, label)
  await user.click(screen.getByRole('button', { name: `Выбрать ${label}` }))
}

const selectFromLibrary = async (label: string) => {
  const user = userEvent.setup()
  render(<InterfaceTestHarness initialEditing withEditor dispatch={vi.fn()} screenId="space" />)
  await searchAndSelect(user, label)
  return user
}

describe('LayoutEditor library and selection', () => {
  it('hides and restores an individual command through library search', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<InterfaceTestHarness initialEditing withEditor dispatch={dispatch} screenId="space" />)
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    await user.click(screen.getByRole('button', { name: 'Скрыть' }))
    await user.type(screen.getByRole('searchbox', { name: 'Поиск элементов' }), 'Карта')
    await user.click(screen.getByRole('button', { name: 'Восстановить Карта M' }))
    expect(screen.getByTestId('layout-space')).toHaveAttribute('data-hidden-count', '0')
    expect(item('space-map')?.hidden).toBe(false)
    expect(dispatch).not.toHaveBeenCalled()
  })

  it('exposes selection geometry, movement, resizing, and compatible destinations', async () => {
    const user = userEvent.setup()
    render(<InterfaceTestHarness initialEditing withEditor dispatch={vi.fn()} screenId="space" />)
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    const selected = screen.getByTestId('selected-item')
    expect(selected).toHaveAccessibleName('Карта M')
    expect(selected).toHaveAttribute('data-x', '0')
    expect(selected).toHaveAttribute('data-y', '13')
    expect(selected).toHaveAttribute('data-width', '3')
    expect(selected).toHaveAttribute('data-height', '1')
    expect(screen.getByRole('button', { name: 'Переместить' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Изменить размер' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Переместить в Команды корабля' })).toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Переместить' }))
    await user.click(screen.getByRole('button', { name: 'Переместить вправо' }))
    expect(selected).toHaveAttribute('data-x', '1')
  })

  it('closes and reinitializes resize controls when the selected item changes', async () => {
    const user = userEvent.setup()
    render(<InterfaceTestHarness initialEditing withEditor dispatch={vi.fn()} screenId="space" />)
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    await user.click(screen.getByRole('button', { name: 'Изменить размер' }))
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Ширина' }), { target: { value: '7' } })

    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    expect(screen.getByRole('button', { name: 'Изменить размер' })).toHaveAttribute('aria-expanded', 'false')
    expect(screen.queryByRole('spinbutton', { name: 'Ширина' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    expect(screen.getByRole('button', { name: 'Изменить размер' })).toHaveAttribute('aria-expanded', 'false')
    expect(screen.queryByRole('spinbutton', { name: 'Ширина' })).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Изменить размер' }))
    expect(screen.getByRole('spinbutton', { name: 'Ширина' })).toHaveValue(3)
    expect(screen.getByRole('spinbutton', { name: 'Высота' })).toHaveValue(1)
  })

  it('hides panel descendants without changing their flags and restores individual visibility', async () => {
    const user = await selectFromLibrary('Команды корабля')
    const childFlags = screenItems().filter((candidate) => candidate.parentId === 'space-hud').map(({ id, hidden }) => ({ id, hidden }))
    await user.click(screen.getByRole('button', { name: 'Скрыть' }))
    expect(screen.queryByRole('button', { name: 'Карта M' })).not.toBeInTheDocument()
    expect(screenItems().filter((candidate) => candidate.parentId === 'space-hud').map(({ id, hidden }) => ({ id, hidden }))).toEqual(childFlags)

    await user.click(screen.getByRole('button', { name: 'Восстановить Команды корабля' }))
    expect(screen.getByRole('button', { name: 'Карта M' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    await user.click(screen.getByRole('button', { name: 'Скрыть' }))
    await searchAndSelect(user, 'Команды корабля')
    await user.click(screen.getByRole('button', { name: 'Скрыть' }))
    await user.click(screen.getByRole('button', { name: 'Восстановить Команды корабля' }))
    expect(screen.queryByRole('button', { name: 'Карта M' })).not.toBeInTheDocument()
    expect(item('space-map')?.hidden).toBe(true)
    expect(item('space-autopilot')?.hidden).toBe(false)
  })

  it('restores hidden commands with a keyboard-accessible library action', async () => {
    const user = userEvent.setup()
    render(<InterfaceTestHarness initialEditing withEditor dispatch={vi.fn()} screenId="space" />)
    for (const label of ['Карта M', 'Автопилот']) {
      await user.click(screen.getByRole('button', { name: label }))
      await user.click(screen.getByRole('button', { name: 'Скрыть' }))
    }
    const restore = screen.getByRole('button', { name: 'Восстановить скрытые команды' })
    restore.focus()
    await user.keyboard('{Enter}')
    expect(item('space-map')?.hidden).toBe(false)
    expect(item('space-autopilot')?.hidden).toBe(false)
    expect(screen.getByRole('button', { name: 'Карта M' })).toBeInTheDocument()
  })
})

describe('LayoutEditor toolbar and keyboard history', () => {
  it('supports keyboard movement without dispatching gameplay', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<InterfaceTestHarness initialEditing withEditor dispatch={dispatch} screenId="space" />)
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    const selected = screen.getByTestId('selected-item')
    const xBefore = Number(selected.getAttribute('data-x'))
    await user.keyboard('{ArrowRight}')
    expect(selected).toHaveAttribute('data-x', String(xBefore + 1))
    expect(dispatch).not.toHaveBeenCalled()
  })

  it('toggles editing and reflects undo/redo availability', async () => {
    const user = userEvent.setup()
    render(<InterfaceTestHarness withEditor dispatch={vi.fn()} screenId="space" />)
    await user.click(screen.getByRole('button', { name: 'Настроить интерфейс' }))
    expect(screen.getByRole('button', { name: 'Готово' })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: 'Отменить' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Повторить' })).toBeDisabled()
    expect(screen.getByRole('button', { name: 'Импорт' })).toBeEnabled()
    expect(screen.getByRole('button', { name: 'Экспорт' })).toBeEnabled()

    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    await user.keyboard('{ArrowRight}')
    await user.click(screen.getByRole('button', { name: 'Отменить' }))
    expect(screen.getByTestId('selected-item')).toHaveAttribute('data-x', '0')
    await user.click(screen.getByRole('button', { name: 'Повторить' }))
    expect(screen.getByTestId('selected-item')).toHaveAttribute('data-x', '1')
    await user.click(screen.getByRole('button', { name: 'Готово' }))
    expect(screen.getByRole('button', { name: 'Настроить интерфейс' })).toBeInTheDocument()
  })

  it('handles undo/redo shortcuts only outside editable inputs', async () => {
    const user = userEvent.setup()
    render(<InterfaceTestHarness initialEditing withEditor dispatch={vi.fn()} screenId="space" />)
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    await user.keyboard('{ArrowRight}')
    await user.keyboard('{Control>}z{/Control}')
    expect(screen.getByTestId('selected-item')).toHaveAttribute('data-x', '0')
    await user.keyboard('{Control>}{Shift>}z{/Shift}{/Control}')
    expect(screen.getByTestId('selected-item')).toHaveAttribute('data-x', '1')

    const search = screen.getByRole('searchbox', { name: 'Поиск элементов' })
    search.focus()
    await user.keyboard('{ArrowRight}')
    await user.keyboard('{Control>}z{/Control}')
    expect(screen.getByTestId('selected-item')).toHaveAttribute('data-x', '1')
    expect(screen.getByRole('button', { name: 'Повторить' })).toBeDisabled()
  })
})

describe('LayoutEditor resize rejection and resets', () => {
  it('rejects child-overflow resize with the exact reason and no document change', async () => {
    const initial = createDefaultInterfaceDocument()
    const hudCommands = initial.screens.space.items.filter((candidate) => (
      ['space-map', 'space-autopilot', 'space-end-turn', 'space-weapons-toggle'].includes(candidate.id)
    ))
    for (const command of hudCommands) {
      command.parentId = 'space-hud'
      command.width = 12
    }
    const user = userEvent.setup()
    renderProbedEditor(initial)
    await searchAndSelect(user, 'Команды корабля')
    const before = screen.getByTestId('layout-space').getAttribute('data-layout')
    await user.click(screen.getByRole('button', { name: 'Изменить размер' }))
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Ширина' }), { target: { value: '12' } })
    fireEvent.change(screen.getByRole('spinbutton', { name: 'Высота' }), { target: { value: '3' } })
    await user.click(screen.getByRole('button', { name: 'Применить размер' }))
    expect(screen.getByRole('alert')).toHaveTextContent('Размер недоступен: кнопки не помещаются в панель')
    expect(screen.getByTestId('layout-space').getAttribute('data-layout')).toBe(before)
    expect(screen.getByRole('button', { name: 'Отменить' })).toBeDisabled()
  })

  it('confirms screen reset while preserving other screens and the selected theme', async () => {
    const initial = createDefaultInterfaceDocument()
    initial.themeId = 'minimal'
    initial.screens.space.items.find((candidate) => candidate.id === 'space-map')!.x = 1
    initial.screens.planet.items.find((candidate) => candidate.id === 'planet-takeoff')!.hidden = true
    const user = userEvent.setup()
    renderProbedEditor(initial)

    await user.click(screen.getByRole('button', { name: 'Сбросить экран' }))
    expect(screen.getByRole('dialog')).toBeInTheDocument()
    expect(probedDocument()).toEqual(initial)
    await user.click(screen.getByRole('button', { name: 'Подтвердить сброс' }))

    const expected = createDefaultInterfaceDocument()
    expect(probedDocument().screens.space).toEqual(expected.screens.space)
    expect(probedDocument().screens.planet).toEqual(initial.screens.planet)
    expect(probedDocument().themeId).toBe('minimal')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('confirms full reset to the known-good tactical document', async () => {
    const initial = createDefaultInterfaceDocument()
    initial.themeId = 'minimal'
    initial.screens.map.items[0].hidden = true
    initial.screens.space.items.find((candidate) => candidate.id === 'space-map')!.hidden = true
    const user = userEvent.setup()
    renderProbedEditor(initial)

    await user.click(screen.getByRole('button', { name: 'Сбросить интерфейс' }))
    expect(probedDocument()).toEqual(initial)
    await user.click(screen.getByRole('button', { name: 'Подтвердить сброс' }))
    expect(probedDocument()).toEqual(createDefaultInterfaceDocument())
  })
})

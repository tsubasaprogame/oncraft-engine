import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it } from 'vitest'
import App from './App'

afterEach(cleanup)

const scene = () => screen.getByRole('group', { name: 'Объекты тактической сцены' })
const sceneTarget = (name: string) => {
  const targets = within(scene()).getAllByRole('button', { name }).filter((target) => target.classList.contains('space-object'))
  expect(targets).toHaveLength(1)
  return targets[0]
}
const radar = () => screen.getByRole('group', { name: 'Радар' })

describe('configurable shell editing', () => {
  it('renders resources and in-scene actions through the consolidated space layout', () => {
    render(<App />)
    const layout = screen.getByTestId('layout-space')
    expect(within(layout).getByTestId('layout-space-panel-topbar-resources')).toBeInTheDocument()
    expect(within(layout).getByTitle('Кредиты')).toBeInTheDocument()
    expect(within(layout).getByTitle('Игровой ход')).toHaveTextContent('Ход 12')
    expect(screen.queryByTestId('layout-topbar')).not.toBeInTheDocument()
    expect(screen.queryByTestId('layout-spaceContext')).not.toBeInTheDocument()
    expect(within(scene()).getByRole('button', { name: 'Маршрут' })).toHaveAttribute('data-command-id', 'space.route')
    expect(within(scene()).getByRole('button', { name: 'Цены' })).toHaveAttribute('data-command-id', 'space.prices')
    expect(within(scene()).getByRole('button', { name: 'Оружие W' })).toHaveAttribute('data-command-id', 'space.weapons')
  })

  it('suppresses gameplay hotkeys and unregistered controls without blocking layout commands', async () => {
    const user = userEvent.setup()
    render(<App initialEditing />)
    const shell = document.querySelector('.game-shell')
    expect(shell).toHaveAttribute('data-editing', 'true')
    expect(shell).toHaveAttribute('data-theme', 'tactical')

    for (const key of ['w', 'm', '3', ' ']) await user.keyboard(key)
    expect(screen.queryByRole('group', { name: 'Оружие' })).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByText('Ход 12')).toBeInTheDocument()

    await user.click(sceneTarget('Выбрать Мирка'))
    expect(sceneTarget('Выбрать Мирка')).toHaveAttribute('aria-pressed', 'false')
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })
})

describe('visual editor App integration', () => {
  it('mounts the real editor and preserves gameplay isolation while toggling edit mode', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('button', { name: 'Настроить интерфейс' }))
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    const selected = screen.getByTestId('selected-item')
    await user.keyboard('{ArrowRight}')
    expect(selected).toHaveAttribute('data-x', '1')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Готово' }))
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    expect(screen.getByRole('dialog', { name: 'Галактическая карта' })).toBeInTheDocument()
  })
})

describe('final keyboard and selection integration', () => {
  it('uses one keyboard flow for weapons, slots, communication and map', async () => {
    const user = userEvent.setup()
    render(<App />)

    await user.keyboard('w')
    const rail = screen.getByTestId('layout-space-panel-space-weapons')
    await user.keyboard('3')
    expect(within(rail).getByRole('button', { name: /^Слот 3 Импульс/ })).toHaveAttribute('aria-pressed', 'true')

    await user.click(sceneTarget('Выбрать Мирка'))
    await user.keyboard('t')
    expect(screen.getByRole('dialog', { name: 'Канал связи' })).toBeVisible()
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()

    await user.keyboard('m')
    expect(screen.getByRole('dialog', { name: 'Галактическая карта' })).toBeVisible()
    expect(screen.getByRole('button', { name: 'Закрыть панель' })).toHaveFocus()
    await user.keyboard('{Escape}')
    expect(sceneTarget('Выбрать Мирка')).toHaveAttribute('aria-pressed', 'true')
  })

  it.each(['ctrlKey', 'metaKey', 'altKey'] as const)('ignores %s gameplay shortcuts', async (modifier) => {
    const user = userEvent.setup()
    render(<App />)

    for (const key of ['w', 'm', '1', ' ']) {
      fireEvent.keyDown(window, { key, code: key === ' ' ? 'Space' : `Key${key.toUpperCase()}`, [modifier]: true })
    }
    expect(screen.queryByRole('group', { name: 'Оружие' })).not.toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByText('Ход 12')).toBeInTheDocument()

    await user.keyboard('w')
    expect(screen.getByRole('group', { name: 'Оружие' })).toBeInTheDocument()
  })

  it('ignores gameplay shortcuts originating in editable controls', () => {
    render(<App />)
    const controls: HTMLElement[] = [document.createElement('input'), document.createElement('textarea'), document.createElement('select')]
    const editable = document.createElement('div')
    editable.setAttribute('contenteditable', 'true')
    controls.push(editable)
    document.body.append(...controls)

    try {
      for (const control of controls) {
        control.focus()
        for (const key of ['w', 'm', '3', ' ']) {
          fireEvent.keyDown(control, { key, code: key === ' ' ? 'Space' : `Key${key.toUpperCase()}` })
        }
      }
      expect(screen.queryByRole('group', { name: 'Оружие' })).not.toBeInTheDocument()
      expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
      expect(screen.getByText('Ход 12')).toBeInTheDocument()
    } finally {
      controls.forEach((control) => control.remove())
    }
  })

  it('activates the focused map button with Space without ending the turn or opening weapons', async () => {
    const user = userEvent.setup()
    render(<App />)

    screen.getByRole('button', { name: 'Карта M' }).focus()
    await user.keyboard(' ')

    expect(screen.getByRole('dialog', { name: 'Галактическая карта' })).toBeVisible()
    expect(screen.getByText('Ход 12')).toBeInTheDocument()
    expect(screen.queryByRole('group', { name: 'Оружие' })).not.toBeInTheDocument()
  })

  it('activates the focused weapon command with Space instead of ending the turn', async () => {
    const user = userEvent.setup()
    render(<App />)

    const command = within(scene()).getByRole('button', { name: 'Оружие W' })
    command.focus()
    await user.keyboard(' ')

    expect(command).toHaveAttribute('aria-expanded', 'true')
    expect(command).toHaveClass('active')
    expect(screen.getByRole('group', { name: 'Оружие' })).toBeVisible()
    expect(screen.getByText('Ход 12')).toBeInTheDocument()
  })

  it('does not prevent Space or end the turn for links and role-based interactive controls', () => {
    render(<App />)
    const link = document.createElement('a')
    link.href = '#navigation'
    const roleButton = document.createElement('div')
    roleButton.setAttribute('role', 'button')
    const roleTextbox = document.createElement('div')
    roleTextbox.setAttribute('role', 'textbox')
    const controls = [link, roleButton, roleTextbox]
    controls.forEach((control) => {
      control.tabIndex = 0
      document.body.append(control)
    })

    try {
      for (const control of controls) {
        control.focus()
        expect(fireEvent.keyDown(control, { key: ' ', code: 'Space' })).toBe(true)
      }
      expect(screen.getByText('Ход 12')).toBeInTheDocument()
    } finally {
      controls.forEach((control) => control.remove())
    }
  })

  it('keeps Space as end-turn on the non-interactive background', async () => {
    const user = userEvent.setup()
    render(<App />)

    await user.keyboard(' ')

    expect(screen.getByText('Ход 13')).toBeInTheDocument()
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('clears the current object selection with Escape after active UI is closed', async () => {
    const user = userEvent.setup()
    render(<App />)

    const trader = sceneTarget('Выбрать Мирка')
    await user.click(trader)
    await user.keyboard('{Escape}')

    expect(trader).toHaveAttribute('aria-pressed', 'false')
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByText('Ход 12')).toBeInTheDocument()
  })

  it('keeps target and weapon double clicks from selecting Earth', async () => {
    const user = userEvent.setup()
    render(<App />)

    const trader = sceneTarget('Выбрать Мирка')
    await user.dblClick(trader)
    expect(trader).toHaveAttribute('aria-pressed', 'true')
    expect(within(radar()).getByRole('button', { name: 'Выбрать Мирка' })).toHaveAttribute('aria-pressed', 'true')
    expect(sceneTarget('Выбрать Земля')).toHaveAttribute('aria-pressed', 'false')

    await user.keyboard('w')
    const rail = screen.getByTestId('layout-space-panel-space-weapons')
    await user.dblClick(within(rail).getByRole('button', { name: /^Слот 2 Ракеты/ }))
    expect(trader).toHaveAttribute('aria-pressed', 'true')
    expect(within(radar()).getByRole('button', { name: 'Выбрать Мирка' })).toHaveAttribute('aria-pressed', 'true')
  })
})

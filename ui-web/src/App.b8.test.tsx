import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it } from 'vitest'
import App from './App'

afterEach(() => {
  cleanup()
  window.localStorage.clear()
})

describe('B8 live HUD integration', () => {
  it('opens the shared player overlay with a button and P shortcut', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('button', { name: /Пилот/ }))
    expect(screen.getByRole('dialog', { name: 'Пилот' })).toBeInTheDocument()
    expect(screen.getByTestId('player-panel')).toBeInTheDocument()
    await user.keyboard('{Escape}')
    await user.keyboard('p')
    expect(screen.getByRole('dialog', { name: 'Пилот' })).toBeInTheDocument()
  })

  it('opens ship and inventory from the shared utility bar', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('button', { name: 'Корабль' }))
    expect(screen.getByRole('dialog', { name: 'Корабль и комплектация' })).toBeInTheDocument()
    expect(screen.getByTestId('ship-loadout')).toBeInTheDocument()
    await user.keyboard('{Escape}')
    await user.click(screen.getByRole('button', { name: /Инвентарь/ }))
    expect(screen.getByTestId('inventory-panel')).toBeInTheDocument()
  })

  it('searches, saves one persistent note, and removes it', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.keyboard('/')
    await user.type(screen.getByRole('searchbox', { name: 'Поиск' }), 'Вега')
    await user.click(screen.getByRole('button', { name: 'В заметки: Вега' }))
    await user.keyboard('{Escape}')
    await user.keyboard('/')
    expect(screen.getByRole('button', { name: 'Удалить заметку: Вега' })).toBeInTheDocument()
    await waitFor(() => expect(window.localStorage.getItem('oncraft-ui-notes:v1')).toContain('system-vega'))
    await user.click(screen.getByRole('button', { name: 'Удалить заметку: Вега' }))
    expect(screen.queryByRole('button', { name: 'Удалить заметку: Вега' })).not.toBeInTheDocument()
  })

  it('opens journal and radial settings with working interface preferences', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.keyboard('j')
    expect(screen.getByRole('dialog', { name: 'Журнал заданий' })).toBeInTheDocument()
    await user.keyboard('{Escape}')
    await user.keyboard('{Escape}')
    await user.keyboard('{Escape}')
    expect(screen.getByRole('dialog', { name: 'Меню игры' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /Настройки/ }))
    expect(screen.getByRole('dialog', { name: 'Настройки' })).toBeInTheDocument()
    await user.selectOptions(screen.getByLabelText('Масштаб интерфейса'), '110')
    await user.click(screen.getByLabelText('Уменьшить анимацию'))
    expect(screen.getByTestId('game-shell')).toHaveAttribute('data-reduced-motion', 'true')
    expect(screen.getByTestId('game-shell')).toHaveStyle({ '--ui-scale': '1.1' } as unknown as Record<string, string>)
    expect(screen.queryByRole('button', { name: /Сохранить игру/ })).not.toBeInTheDocument()
  })

  it('keeps save, load, and exit honestly unavailable', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.keyboard('{Escape}')
    await user.keyboard('{Escape}')
    for (const name of ['Сохранить игру', 'Загрузить игру', 'Выйти в главное меню']) {
      expect(screen.getByRole('button', { name: new RegExp(name) })).toBeDisabled()
    }
  })
})

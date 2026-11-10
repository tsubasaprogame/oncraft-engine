import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../data/demo'
import { CommodityMarket } from './planet/CommodityMarket'
import { ShipLoadout } from './planet/ShipLoadout'
import { PlanetScreen } from './PlanetScreen'

afterEach(cleanup)

describe('keyboard tabs pattern', () => {
  it('links planet tabs to their panel and navigates with arrow keys', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<PlanetScreen state={{ ...initialGameState, screen: 'planet' }} dispatch={dispatch} />)
    const port = screen.getByRole('tab', { name: 'Космопорт' })
    expect(port).toHaveAttribute('aria-controls', 'planet-mode-panel')
    expect(screen.getByRole('tabpanel', { name: 'Космопорт' })).toHaveAttribute('aria-labelledby', port.id)
    port.focus()
    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('tab', { name: 'Оборудование' })).toHaveFocus()
    expect(dispatch).toHaveBeenCalledWith({ type: 'planet/mode', mode: 'equipment' })
  })

  it('links loadout slots to their panel and navigates with arrow keys', async () => {
    const user = userEvent.setup()
    render(<ShipLoadout state={initialGameState} dispatch={vi.fn()} />)
    const weapon = screen.getByRole('tab', { name: 'Оружие 5' })
    await user.click(weapon)
    expect(weapon).toHaveAttribute('aria-controls')
    const panel = screen.getByRole('tabpanel', { name: 'Оружие 5' })
    expect(panel).toHaveAttribute('aria-labelledby', weapon.id)
    weapon.focus()
    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('tab', { name: 'Сканер' })).toHaveFocus()
    expect(screen.getByRole('tabpanel', { name: 'Сканер' })).toBeVisible()
  })

  it('links commodity categories to their panel and navigates with arrow keys', async () => {
    const user = userEvent.setup()
    render(<CommodityMarket state={initialGameState} dispatch={vi.fn()} />)
    const all = screen.getByRole('tab', { name: 'Все товары' })
    expect(all).toHaveAttribute('aria-controls')
    const panel = screen.getByRole('tabpanel', { name: 'Все товары' })
    expect(panel).toHaveAttribute('aria-labelledby', all.id)
    all.focus()
    await user.keyboard('{ArrowRight}')
    expect(screen.getByRole('tab', { name: 'Продовольствие' })).toHaveFocus()
    expect(screen.getByRole('tabpanel', { name: 'Продовольствие' })).toBeVisible()
  })
})

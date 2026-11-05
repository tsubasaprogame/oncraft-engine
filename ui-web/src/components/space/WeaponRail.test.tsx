import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { WeaponRail } from './WeaponRail'

afterEach(cleanup)

describe('WeaponRail target-required commands', () => {
  it('disables mass targeting with a visible accessible reason when no target is selected', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(
      <WeaponRail
        weapons={initialGameState.weapons}
        activeSlot={0}
        selectedTarget={null}
        onSelect={vi.fn()}
        dispatch={dispatch}
      />,
    )

    const all = screen.getByRole('button', { name: 'Все на цель' })
    const unassigned = screen.getByRole('button', { name: 'Неназначенные' })
    const reason = 'Выберите цель, чтобы назначить оружие'
    expect(all).toBeDisabled()
    expect(unassigned).toBeDisabled()
    expect(all).toHaveAccessibleDescription(reason)
    expect(unassigned).toHaveAccessibleDescription(reason)
    expect(screen.getByText(reason)).toBeVisible()

    await user.click(all)
    await user.click(unassigned)
    expect(dispatch).not.toHaveBeenCalled()
  })

  it('shows damage types and explains empty slot selection', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const onSelect = vi.fn()
    render(
      <WeaponRail
        weapons={initialGameState.weapons}
        activeSlot={0}
        selectedTarget="pirate"
        onSelect={onSelect}
        dispatch={dispatch}
      />,
    )

    expect(screen.getByRole('button', { name: /^Слот 1 Лазер MK II/ })).toHaveTextContent('Энергетический')
    expect(screen.getByRole('button', { name: /^Слот 2 Ракеты/ })).toHaveTextContent('Взрывной')
    await user.click(screen.getByRole('button', { name: /^Слот 5 Пустой слот/ }))
    expect(onSelect).toHaveBeenCalledWith(4)
    expect(dispatch).toHaveBeenCalledWith({ type: 'notice', message: 'Пустой слот: установите оружие перед назначением цели' })
  })
})

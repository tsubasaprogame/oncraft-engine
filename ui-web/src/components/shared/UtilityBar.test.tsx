import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { UtilityBar } from './UtilityBar'

afterEach(cleanup)

describe('UtilityBar', () => {
  it('ends a space turn from the right-hand utility actions', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { container } = render(<UtilityBar state={{ ...initialGameState, screen: 'space' }} dispatch={dispatch} onMenu={vi.fn()} />)

    expect(container.querySelector('.menu-launcher')).not.toBeNull()
    expect(container.querySelector('.utility-actions')).not.toBeNull()
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'turn/end' })
  })

  it('does not show end turn on the planet', () => {
    render(<UtilityBar state={{ ...initialGameState, screen: 'planet' }} dispatch={vi.fn()} onMenu={vi.fn()} />)

    expect(screen.queryByRole('button', { name: 'Завершить ход Space' })).not.toBeInTheDocument()
  })
})

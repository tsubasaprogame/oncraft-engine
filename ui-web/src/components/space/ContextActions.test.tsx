import { act, cleanup, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { demoTargets } from '../../data/demo'
import { ContextActions } from './ContextActions'

afterEach(cleanup)

describe('ContextActions', () => {
  it('exposes the real route action while external commands hide duplicate controls', () => {
    const dispatch = vi.fn()
    const registerLocal = vi.fn()
    const target = demoTargets.find((candidate) => candidate.id === 'earth')!
    render(
      <ContextActions
        target={target}
        route={null}
        dispatch={dispatch}
        registerLocal={registerLocal}
        externalCommands
      />,
    )

    expect(screen.queryByRole('button', { name: 'Маршрут' })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: 'Цены' })).not.toBeInTheDocument()
    const local = registerLocal.mock.lastCall?.[0]
    expect(local.getSpaceContextSelection()).toEqual({ targetId: 'earth', confirmingRoute: false })
    act(() => local.primary())
    expect(dispatch).toHaveBeenCalledWith({ type: 'route/set', targetId: 'earth' })
  })
})

import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { initialGameState } from '../data/demo'
import { TopBar } from './TopBar'

afterEach(cleanup)

describe('TopBar', () => {
  it('preserves the standalone chrome and resource readouts', () => {
    render(<TopBar state={initialGameState} />)
    expect(screen.getByRole('banner')).toBeInTheDocument()
    expect(screen.getByLabelText('OnCraft')).toBeInTheDocument()
    expect(screen.getByTitle('Кредиты')).toHaveTextContent('12 840')
    expect(screen.getByTitle('Топливо')).toHaveTextContent('38 / 60')
    expect(screen.getByTitle('Игровой ход')).toHaveTextContent('Ход 12')
  })

  it('provides a resources-only variant for the registered panel', () => {
    render(<TopBar state={initialGameState} variant="resources" />)
    expect(screen.queryByRole('banner')).not.toBeInTheDocument()
    expect(screen.getByRole('region', { name: 'Ресурсы игрока' })).toBeInTheDocument()
    expect(screen.getByTitle('Корпус корабля')).toHaveTextContent('76%')
  })
})

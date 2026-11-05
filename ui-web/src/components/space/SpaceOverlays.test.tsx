import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it } from 'vitest'
import { initialGameState } from '../../data/demo'
import { PriceSummary } from './PriceSummary'
import { ScanPanel } from './ScanPanel'

afterEach(cleanup)

describe('ScanPanel', () => {
  it('reveals target modules and cargo on success', () => {
    render(<ScanPanel state={{ ...initialGameState, selectedTargetId: 'trader' }} />)
    expect(screen.getByRole('heading', { name: 'Мирка' })).toBeInTheDocument()
    expect(screen.getByText('Сканер MK I')).toBeInTheDocument()
    expect(screen.getByText('Медицина ×4')).toBeInTheDocument()
    expect(screen.getByText('Дистанция')).toBeInTheDocument()
    expect(screen.getByText(/1\s?900 км/)).toBeInTheDocument()
  })

  it('shows the exact insufficient-power reason without revealing protected data', () => {
    render(<ScanPanel state={{ ...initialGameState, selectedTargetId: 'pirate' }} />)
    expect(screen.getByRole('alert')).toHaveTextContent('Мощность сканера 55 ниже защиты цели 72')
    expect(screen.queryByText('Импульсный лазер')).not.toBeInTheDocument()
    expect(screen.queryByText('Неизвестно')).not.toBeInTheDocument()
  })

  it('explains when no target is selected', () => {
    render(<ScanPanel state={{ ...initialGameState, selectedTargetId: null }} />)
    expect(screen.getByText('Цель для сканирования не выбрана')).toBeInTheDocument()
  })
})

describe('PriceSummary', () => {
  it('is read-only and explains landing availability', () => {
    render(<PriceSummary commodities={initialGameState.commodities} />)
    expect(screen.getByText('Цены доступны при посадке')).toBeInTheDocument()
    expect(screen.getByRole('table', { name: 'Сводка цен' })).toBeInTheDocument()
    expect(screen.getByText('Пищевые блоки')).toBeInTheDocument()
    expect(screen.getByText('40 кр.')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Купить|Продать|покупку|продажу/ })).not.toBeInTheDocument()
  })
})

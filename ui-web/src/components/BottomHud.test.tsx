import { cleanup, render, screen } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../data/demo'
import { BottomHud } from './BottomHud'

afterEach(cleanup)

describe('BottomHud command reasons', () => {
  it('exposes concrete disabled reasons when no target or pilot is available', () => {
    render(<BottomHud state={{ ...initialGameState, screen: 'space', selectedTargetId: null }} dispatch={vi.fn()} variant="space" />)

    expect(screen.getByRole('button', { name: 'Автопилот' })).toHaveAccessibleDescription('Выберите объект текущей системы для автопилота')
    expect(screen.getByRole('button', { name: 'Связь T' })).toHaveAccessibleDescription('Выберите корабль для связи')
    expect(screen.getByRole('button', { name: 'Сканер I' })).toHaveAccessibleDescription('Выберите объект для сканирования')
  })
})

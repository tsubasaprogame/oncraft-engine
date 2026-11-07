import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { JournalPanel } from './JournalPanel'
import { NewsPanel } from './NewsPanel'
import { SearchPanel } from './SearchPanel'
import type { NoteItem } from './notes'

afterEach(cleanup)

const vegaNote: NoteItem = {
  id: 'system-vega',
  title: 'Вега',
  description: 'Система · точка перехода',
  reference: { kind: 'overlay', id: 'map' },
}

describe('SearchPanel', () => {
  it('searches real destinations, scrolls results, and opens the galaxy', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { container } = render(<SearchPanel state={initialGameState} dispatch={dispatch} notes={[]} onAddNote={vi.fn()} onRemoveNote={vi.fn()} />)
    await user.type(screen.getByRole('searchbox', { name: 'Поиск' }), 'Вега')
    expect(container.querySelector('.search-results')).toHaveClass('search-results')
    await user.click(screen.getByRole('button', { name: /Вега.*Система/ }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'overlay/open', overlay: 'map' })
  })

  it('deduplicates saved references and removes notes', async () => {
    const user = userEvent.setup()
    const onAddNote = vi.fn()
    const onRemoveNote = vi.fn()
    const { rerender } = render(<SearchPanel state={initialGameState} dispatch={vi.fn()} notes={[]} onAddNote={onAddNote} onRemoveNote={onRemoveNote} />)
    await user.type(screen.getByRole('searchbox', { name: 'Поиск' }), 'Вега')
    await user.click(screen.getByRole('button', { name: 'В заметки: Вега' }))
    expect(onAddNote).toHaveBeenCalledWith(vegaNote)
    rerender(<SearchPanel state={initialGameState} dispatch={vi.fn()} notes={[vegaNote]} onAddNote={onAddNote} onRemoveNote={onRemoveNote} />)
    expect(screen.queryByRole('button', { name: 'В заметки: Вега' })).not.toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Удалить заметку: Вега' }))
    expect(onRemoveNote).toHaveBeenCalledWith('system-vega')
  })
})

describe('NewsPanel', () => {
  it('expands demo news and saves a stable note', async () => {
    const user = userEvent.setup()
    const onAddNote = vi.fn()
    render(<NewsPanel state={initialGameState} notes={[]} onAddNote={onAddNote} />)
    await user.click(screen.getByRole('button', { name: /Транспортный совет/ }))
    await user.click(screen.getByRole('button', { name: /В заметки: Транспортный совет/ }))
    expect(onAddNote).toHaveBeenCalledWith(expect.objectContaining({ id: 'news-vega-flights' }))
  })

  it('does not invent live news', () => {
    render(<NewsPanel state={{ ...initialGameState, runtime: 'live' }} notes={[]} onAddNote={vi.fn()} />)
    expect(screen.getByText('Игровой мир пока не передал новостные сводки.')).toBeVisible()
    expect(screen.queryByText(/Транспортный совет/)).not.toBeInTheDocument()
  })
})

describe('JournalPanel', () => {
  it('tracks one quest and hides completed branches', async () => {
    const user = userEvent.setup()
    render(<JournalPanel state={initialGameState} dispatch={vi.fn()} />)
    await user.click(screen.getByRole('button', { name: /Сигнал над Вегой/ }))
    await user.click(screen.getByRole('button', { name: 'Отслеживать' }))
    expect(screen.getByRole('button', { name: '◆ Отслеживается' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Скрыть завершённые' }))
    expect(screen.queryByText('Первый контракт')).not.toBeInTheDocument()
  })

  it('does not invent live activities', () => {
    render(<JournalPanel state={{ ...initialGameState, runtime: 'live' }} dispatch={vi.fn()} />)
    expect(screen.getByText('Игровой мир пока не передал активности и задания.')).toBeVisible()
    expect(screen.queryByText('Тихий канал')).not.toBeInTheDocument()
  })
})

import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { useInterface } from './InterfaceContext'
import { serializeLayout } from './persistence'
import { INTERFACE_STORAGE_KEY, createDefaultInterfaceDocument } from './schema'
import type { InterfaceDocumentV1 } from './schema'
import { InterfaceTestHarness } from './testHarness'

class MemoryStorage implements Storage {
  private readonly values = new Map<string, string>()

  get length() { return this.values.size }
  clear() { this.values.clear() }
  getItem(key: string) { return this.values.get(key) ?? null }
  key(index: number) { return [...this.values.keys()][index] ?? null }
  removeItem(key: string) { this.values.delete(key) }
  setItem(key: string, value: string) { this.values.set(key, value) }
}

afterEach(() => {
  cleanup()
  vi.useRealTimers()
  vi.restoreAllMocks()
})

function PersistenceProbe() {
  const { state } = useInterface()
  return <output aria-label="persistence probe">{JSON.stringify({
    document: state.present,
    past: state.past.length,
    future: state.future.length,
    editing: state.editing,
    selectedItemId: state.selectedItemId,
  })}</output>
}

const probe = () => JSON.parse(screen.getByLabelText('persistence probe').textContent ?? '{}') as {
  document: InterfaceDocumentV1
  past: number
  future: number
  editing: boolean
  selectedItemId: string | null
}

const renderEditor = (storage: Storage, initialDocument?: InterfaceDocumentV1) => render(
  <InterfaceTestHarness initialEditing withEditor storage={storage} initialDocument={initialDocument} dispatch={vi.fn()} screenId="space">
    <PersistenceProbe />
  </InterfaceTestHarness>,
)

const importFile = (document: unknown): File => new File(
  [typeof document === 'string' ? document : serializeLayout(document as InterfaceDocumentV1)],
  'interface.json',
  { type: 'application/json' },
)

const deferred = <T,>() => {
  let resolve!: (value: T) => void
  let reject!: (reason: Error) => void
  const promise = new Promise<T>((resolvePromise, rejectPromise) => {
    resolve = resolvePromise
    reject = rejectPromise
  })
  return { promise, resolve, reject }
}

const deferredImport = (document: InterfaceDocumentV1) => {
  const file = importFile(document)
  const read = deferred<string>()
  vi.spyOn(file, 'text').mockReturnValue(read.promise)
  return { file, read, text: serializeLayout(document) }
}

describe('provider autosave and stored layout loading', () => {
  it('loads a valid stored interface instead of defaults', () => {
    const storage = new MemoryStorage()
    const stored = createDefaultInterfaceDocument()
    stored.themeId = 'minimal'
    stored.screens.space.items.find((item) => item.id === 'space-map')!.hidden = true
    storage.setItem(INTERFACE_STORAGE_KEY, serializeLayout(stored))

    renderEditor(storage)
    expect(probe().document).toEqual(stored)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('keeps fresh defaults and reports the concrete stored-data error', () => {
    const storage = new MemoryStorage()
    storage.setItem(INTERFACE_STORAGE_KEY, '{"version":2}')

    renderEditor(storage)
    expect(probe().document).toEqual(createDefaultInterfaceDocument())
    expect(screen.getByRole('alert')).toHaveTextContent('Неподдерживаемая версия интерфейса')
  })

  it('autosaves only document changes after a 250 ms debounce', () => {
    vi.useFakeTimers()
    const storage = new MemoryStorage()
    const setItem = vi.spyOn(storage, 'setItem')
    const initial = createDefaultInterfaceDocument()
    renderEditor(storage, initial)

    fireEvent.click(screen.getByRole('button', { name: 'Выбрать Карта M' }))
    fireEvent.click(screen.getByRole('button', { name: 'Скрыть' }))
    expect(setItem).not.toHaveBeenCalled()
    act(() => { vi.advanceTimersByTime(249) })
    expect(setItem).not.toHaveBeenCalled()
    act(() => { vi.advanceTimersByTime(1) })

    expect(setItem).toHaveBeenCalledTimes(1)
    const saved = JSON.parse(storage.getItem(INTERFACE_STORAGE_KEY) ?? '{}') as InterfaceDocumentV1
    expect(saved.screens.space.items.find((item) => item.id === 'space-map')?.hidden).toBe(true)
    expect(Object.keys(saved)).toEqual(['version', 'themeId', 'screens'])
    expect(storage.getItem(INTERFACE_STORAGE_KEY)).not.toContain('selectedItemId')
    expect(storage.getItem(INTERFACE_STORAGE_KEY)).not.toContain('editing')
    expect(storage.getItem(INTERFACE_STORAGE_KEY)).not.toContain('past')

    fireEvent.click(screen.getByRole('button', { name: 'Готово' }))
    act(() => { vi.advanceTimersByTime(1000) })
    expect(setItem).toHaveBeenCalledTimes(1)
    expect(probe().editing).toBe(false)
  })

  it('debounces the selected theme into the saved JSON without changing layout or history', () => {
    vi.useFakeTimers()
    const storage = new MemoryStorage()
    const setItem = vi.spyOn(storage, 'setItem')
    const initial = createDefaultInterfaceDocument()
    renderEditor(storage, initial)

    fireEvent.change(screen.getByLabelText('Тема интерфейса'), { target: { value: 'minimal' } })
    expect(probe().document.themeId).toBe('minimal')
    expect(setItem).not.toHaveBeenCalled()
    act(() => { vi.advanceTimersByTime(249) })
    expect(setItem).not.toHaveBeenCalled()
    act(() => { vi.advanceTimersByTime(1) })

    expect(setItem).toHaveBeenCalledTimes(1)
    const saved = JSON.parse(storage.getItem(INTERFACE_STORAGE_KEY) ?? '{}') as InterfaceDocumentV1
    expect(saved.themeId).toBe('minimal')
    expect(saved.screens).toEqual(initial.screens)
    expect(storage.getItem(INTERFACE_STORAGE_KEY)).toBe(serializeLayout({ ...initial, themeId: 'minimal' }))
    expect(probe().past).toBe(0)
    expect(probe().future).toBe(0)
  })

  it('reports session-only persistence without clearing the in-memory document', () => {
    vi.useFakeTimers()
    const storage = new MemoryStorage()
    vi.spyOn(storage, 'setItem').mockImplementation(() => { throw new Error('quota') })
    renderEditor(storage, createDefaultInterfaceDocument())

    fireEvent.click(screen.getByRole('button', { name: 'Выбрать Карта M' }))
    fireEvent.click(screen.getByRole('button', { name: 'Скрыть' }))
    act(() => { vi.advanceTimersByTime(250) })

    expect(screen.getByRole('alert')).toHaveTextContent('Изменения сохранены только в текущей сессии')
    expect(probe().document.screens.space.items.find((item) => item.id === 'space-map')?.hidden).toBe(true)
    expect(probe().past).toBe(1)
  })
})

describe('atomic JSON import and export', () => {
  it('imports a valid document once into history and autosaves it', async () => {
    const storage = new MemoryStorage()
    const setItem = vi.spyOn(storage, 'setItem')
    const original = createDefaultInterfaceDocument()
    const imported = createDefaultInterfaceDocument()
    imported.themeId = 'minimal'
    imported.screens.space.items.find((item) => item.id === 'space-map')!.hidden = true
    renderEditor(storage, original)

    const input = screen.getByLabelText('Импорт интерфейса')
    expect(input).toHaveAttribute('type', 'file')
    expect(input).toHaveAttribute('accept', 'application/json,.json')
    fireEvent.change(input, { target: { files: [importFile(imported)] } })
    await waitFor(() => expect(probe().document).toEqual(imported))

    expect(probe().past).toBe(1)
    expect(probe().future).toBe(0)
    expect(setItem).not.toHaveBeenCalled()
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 275)) })
    expect(setItem).toHaveBeenCalledTimes(1)
    expect(storage.getItem(INTERFACE_STORAGE_KEY)).toBe(serializeLayout(imported))

    fireEvent.click(screen.getByRole('button', { name: 'Отменить' }))
    expect(probe().document).toEqual(original)
    expect(probe().past).toBe(0)
    expect(probe().future).toBe(1)
  })

  it('rejects invalid import without history, document, or storage changes', async () => {
    const storage = new MemoryStorage()
    const setItem = vi.spyOn(storage, 'setItem')
    const original = createDefaultInterfaceDocument()
    original.themeId = 'minimal'
    renderEditor(storage, original)

    fireEvent.change(screen.getByLabelText('Импорт интерфейса'), {
      target: { files: [importFile('{"version":2}')] },
    })
    await waitFor(() => expect(screen.getByRole('alert')).toHaveTextContent('Неподдерживаемая версия интерфейса'))
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 300)) })

    expect(probe().document).toEqual(original)
    expect(probe().past).toBe(0)
    expect(probe().future).toBe(0)
    expect(setItem).not.toHaveBeenCalled()
  })

  it('keeps only the latest import when deferred reads finish in reverse order', async () => {
    const storage = new MemoryStorage()
    const setItem = vi.spyOn(storage, 'setItem')
    const original = createDefaultInterfaceDocument()
    const olderDocument = createDefaultInterfaceDocument()
    olderDocument.themeId = 'minimal'
    const latestDocument = createDefaultInterfaceDocument()
    latestDocument.screens.space.items.find((item) => item.id === 'space-map')!.hidden = true
    const older = deferredImport(olderDocument)
    const latest = deferredImport(latestDocument)
    renderEditor(storage, original)
    const input = screen.getByLabelText('Импорт интерфейса')

    fireEvent.change(input, { target: { files: [older.file] } })
    fireEvent.change(input, { target: { files: [latest.file] } })
    await act(async () => {
      latest.read.resolve(latest.text)
      await latest.read.promise
    })
    await waitFor(() => expect(probe().document).toEqual(latestDocument))

    await act(async () => {
      older.read.resolve(older.text)
      await older.read.promise
    })
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 300)) })

    expect(probe().document).toEqual(latestDocument)
    expect(probe().past).toBe(1)
    expect(setItem).toHaveBeenCalledTimes(1)
    expect(storage.getItem(INTERFACE_STORAGE_KEY)).toBe(serializeLayout(latestDocument))
  })

  it('ignores a stale read error after the latest import succeeds', async () => {
    const storage = new MemoryStorage()
    const original = createDefaultInterfaceDocument()
    const latestDocument = createDefaultInterfaceDocument()
    latestDocument.themeId = 'minimal'
    const older = deferredImport(createDefaultInterfaceDocument())
    const latest = deferredImport(latestDocument)
    renderEditor(storage, original)
    const input = screen.getByLabelText('Импорт интерфейса')

    fireEvent.change(input, { target: { files: [older.file] } })
    fireEvent.change(input, { target: { files: [latest.file] } })
    await act(async () => {
      latest.read.resolve(latest.text)
      await latest.read.promise
    })
    await waitFor(() => expect(probe().document).toEqual(latestDocument))

    await act(async () => {
      older.read.reject(new Error('stale read failed'))
      await older.read.promise.catch(() => undefined)
    })

    expect(probe().document).toEqual(latestDocument)
    expect(probe().past).toBe(1)
    expect(screen.queryByRole('alert')).not.toBeInTheDocument()
  })

  it('invalidates a pending import when editing closes', async () => {
    const storage = new MemoryStorage()
    const setItem = vi.spyOn(storage, 'setItem')
    const original = createDefaultInterfaceDocument()
    const pending = deferredImport(createDefaultInterfaceDocument())
    renderEditor(storage, original)

    fireEvent.change(screen.getByLabelText('Импорт интерфейса'), { target: { files: [pending.file] } })
    fireEvent.click(screen.getByRole('button', { name: 'Готово' }))
    await act(async () => {
      pending.read.resolve(pending.text)
      await pending.read.promise
    })
    await act(async () => { await new Promise((resolve) => setTimeout(resolve, 300)) })

    expect(probe().document).toEqual(original)
    expect(probe().past).toBe(0)
    expect(probe().editing).toBe(false)
    expect(setItem).not.toHaveBeenCalled()
  })

  it('exports the current document as oncraft-interface-v1.json', async () => {
    const storage = new MemoryStorage()
    const document = createDefaultInterfaceDocument()
    document.themeId = 'minimal'
    const createObjectURL = vi.fn((blob: Blob) => {
      void blob
      return 'blob:oncraft-interface'
    })
    const revokeObjectURL = vi.fn()
    Object.defineProperty(URL, 'createObjectURL', { configurable: true, value: createObjectURL })
    Object.defineProperty(URL, 'revokeObjectURL', { configurable: true, value: revokeObjectURL })
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)
    renderEditor(storage, document)

    fireEvent.click(screen.getByRole('button', { name: 'Экспорт' }))

    expect(createObjectURL).toHaveBeenCalledTimes(1)
    const blob = createObjectURL.mock.calls[0][0] as Blob
    expect(blob.type).toBe('application/json')
    expect(await blob.text()).toBe(serializeLayout(document))
    const anchor = click.mock.instances[0] as HTMLAnchorElement
    expect(anchor.download).toBe('oncraft-interface-v1.json')
    expect(anchor.href).toBe('blob:oncraft-interface')
    expect(revokeObjectURL).toHaveBeenCalledWith('blob:oncraft-interface')
  })
})

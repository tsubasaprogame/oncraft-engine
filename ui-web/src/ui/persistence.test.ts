import { describe, expect, it, vi } from 'vitest'
import { initialLayoutState, layoutReducer } from './layoutReducer'
import { loadLayout, parseLayout, saveLayout, serializeLayout } from './persistence'
import { registryIds } from './registryIds'
import { INTERFACE_STORAGE_KEY, createDefaultInterfaceDocument } from './schema'
import type { InterfaceDocumentV1 } from './schema'

class MemoryStorage implements Storage {
  private readonly values = new Map<string, string>()

  get length() { return this.values.size }
  clear() { this.values.clear() }
  getItem(key: string) { return this.values.get(key) ?? null }
  key(index: number) { return [...this.values.keys()][index] ?? null }
  removeItem(key: string) { this.values.delete(key) }
  setItem(key: string, value: string) { this.values.set(key, value) }
}

const storedDocument = (storage: Storage): InterfaceDocumentV1 => JSON.parse(
  storage.getItem(INTERFACE_STORAGE_KEY) ?? '{}',
) as InterfaceDocumentV1

describe('interface JSON persistence', () => {
  it('round-trips only the interface document', () => {
    const document = createDefaultInterfaceDocument()
    const withGameProgress = Object.assign(document, { credits: 900, targetHull: 12 })

    expect(parseLayout(serializeLayout(withGameProgress), registryIds)).toEqual({
      success: true,
      document: createDefaultInterfaceDocument(),
    })
    expect(serializeLayout(withGameProgress)).not.toContain('credits')
    expect(serializeLayout(withGameProgress)).not.toContain('targetHull')
    expect(Object.keys(JSON.parse(serializeLayout(withGameProgress)))).toEqual(['version', 'themeId', 'screens'])
  })

  it('loads fresh defaults without an error when storage is empty', () => {
    const storage = new MemoryStorage()
    const first = loadLayout(storage, registryIds)
    const second = loadLayout(storage, registryIds)

    expect(first).toEqual({ document: createDefaultInterfaceDocument(), error: null })
    expect(second).toEqual({ document: createDefaultInterfaceDocument(), error: null })
    expect(first.document).not.toBe(second.document)
    expect(first.document.screens.space).not.toBe(second.document.screens.space)
  })

  it('returns a concrete parse error for malformed JSON', () => {
    expect(parseLayout('{not json', registryIds)).toEqual({
      success: false,
      error: 'Некорректная структура файла интерфейса',
    })
  })

  it('returns fresh defaults and the concrete validation error for invalid stored data', () => {
    const storage = new MemoryStorage()
    storage.setItem(INTERFACE_STORAGE_KEY, '{"version":2}')

    expect(loadLayout(storage, registryIds)).toEqual({
      document: createDefaultInterfaceDocument(),
      error: 'Неподдерживаемая версия интерфейса',
    })
  })

  it('handles storage read failures with fresh defaults', () => {
    const storage = new MemoryStorage()
    vi.spyOn(storage, 'getItem').mockImplementation(() => { throw new Error('denied') })

    expect(loadLayout(storage, registryIds)).toEqual({
      document: createDefaultInterfaceDocument(),
      error: 'Не удалось прочитать сохранённый интерфейс',
    })
  })

  it('reports storage write failures without changing the serialized document', () => {
    const storage = new MemoryStorage()
    const document = createDefaultInterfaceDocument()
    const before = serializeLayout(document)
    vi.spyOn(storage, 'setItem').mockImplementation(() => { throw new Error('quota') })

    expect(saveLayout(storage, document)).toEqual({ error: 'Изменения сохранены только в текущей сессии' })
    expect(serializeLayout(document)).toBe(before)
  })

  it('does not overwrite autosave after invalid import', () => {
    const storage = new MemoryStorage()
    const original = createDefaultInterfaceDocument()
    const setItem = vi.spyOn(storage, 'setItem')
    expect(saveLayout(storage, original)).toEqual({ error: null })
    expect(setItem).toHaveBeenCalledTimes(1)

    const result = parseLayout('{"version":2}', registryIds)
    expect(result).toEqual({ success: false, error: 'Неподдерживаемая версия интерфейса' })
    expect(setItem).toHaveBeenCalledTimes(1)
    expect(loadLayout(storage, registryIds)).toEqual({ document: original, error: null })
  })

  it('saves only the complete interface document under the versioned key', () => {
    const storage = new MemoryStorage()
    const document = createDefaultInterfaceDocument()
    document.themeId = 'minimal'
    document.screens.space.items.find((item) => item.id === 'space-map')!.hidden = true

    expect(saveLayout(storage, document)).toEqual({ error: null })
    expect(storage.getItem(INTERFACE_STORAGE_KEY)).toBe(serializeLayout(document))
    expect(storedDocument(storage)).toEqual(document)
    expect(loadLayout(storage, registryIds)).toEqual({ document, error: null })
  })
})

describe('strict imported document rejection', () => {
  const invalidDocument = (mutate: (document: InterfaceDocumentV1) => void): string => {
    const document = createDefaultInterfaceDocument()
    mutate(document)
    return JSON.stringify(document)
  }

  it.each([
    {
      name: 'duplicate item IDs',
      error: 'Повторяющийся идентификатор элемента',
      mutate: (document: InterfaceDocumentV1) => {
        const item = document.screens.space.items.find((candidate) => candidate.id === 'space-map')!
        document.screens.space.items.push(structuredClone(item))
      },
    },
    {
      name: 'duplicate static command instances',
      error: 'Повторяющийся идентификатор элемента',
      mutate: (document: InterfaceDocumentV1) => {
        const item = document.screens.space.items.find((candidate) => candidate.id === 'space-map')!
        document.screens.space.items.push({ ...structuredClone(item), id: 'duplicate-static' })
      },
    },
    {
      name: 'duplicate dynamic command instances',
      error: 'Повторяющийся идентификатор элемента',
      mutate: (document: InterfaceDocumentV1) => {
        const item = document.screens.space.items.find((candidate) => candidate.id === 'space-weapon-slot-0')!
        document.screens.space.items.push({ ...structuredClone(item), id: 'duplicate-dynamic' })
      },
    },
    {
      name: 'missing required commands',
      error: 'Отсутствует обязательная команда',
      mutate: (document: InterfaceDocumentV1) => {
        document.screens.space.items = document.screens.space.items.filter((item) => item.id !== 'space-map')
      },
    },
    {
      name: 'unknown screens',
      error: 'Неизвестный экран интерфейса',
      mutate: (document: InterfaceDocumentV1) => {
        document.screens.unknown = structuredClone(document.screens.map)
      },
    },
    {
      name: 'unknown commands',
      error: 'Неизвестная панель или кнопка',
      mutate: (document: InterfaceDocumentV1) => {
        document.screens.space.items.find((item) => item.id === 'space-map')!.definitionId = 'unknown.command'
      },
    },
    {
      name: 'unknown themes',
      error: 'Неизвестная тема интерфейса',
      mutate: (document: InterfaceDocumentV1) => {
        document.themeId = 'unknown' as InterfaceDocumentV1['themeId']
      },
    },
    {
      name: 'incompatible parents',
      error: 'Некорректная родительская панель',
      mutate: (document: InterfaceDocumentV1) => {
        document.screens.space.items.find((item) => item.id === 'space-map')!.parentId = 'space-radar'
      },
    },
    {
      name: 'non-integer coordinates',
      error: 'Некорректные координаты или размеры',
      mutate: (document: InterfaceDocumentV1) => {
        document.screens.space.items.find((item) => item.id === 'space-map')!.x = 0.5
      },
    },
    {
      name: 'unexpected command payloads',
      error: 'Некорректная структура файла интерфейса',
      mutate: (document: InterfaceDocumentV1) => {
        const item = document.screens.space.items.find((candidate) => candidate.id === 'space-map')!
        Object.assign(item, { payload: { execute: 'alert(1)' } })
      },
    },
    {
      name: 'unexpected root payloads',
      error: 'Некорректная структура файла интерфейса',
      mutate: (document: InterfaceDocumentV1) => {
        Object.assign(document, { payload: { execute: 'alert(1)' } })
      },
    },
    {
      name: 'unexpected screen payloads',
      error: 'Некорректная структура файла интерфейса',
      mutate: (document: InterfaceDocumentV1) => {
        Object.assign(document.screens.space, { payload: { execute: 'alert(1)' } })
      },
    },
  ])('rejects $name with a concrete error', ({ mutate, error }) => {
    expect(parseLayout(invalidDocument(mutate), registryIds)).toEqual({ success: false, error })
  })
})

describe('document/import reducer operation', () => {
  it('commits an imported document as exactly one undoable operation, even when identical', () => {
    const original = createDefaultInterfaceDocument()
    const imported = createDefaultInterfaceDocument()
    const state = { ...initialLayoutState, present: original, past: [], future: [original] }

    const result = layoutReducer(state, { type: 'document/import', document: imported })
    expect(result.present).toEqual(imported)
    expect(result.past).toHaveLength(1)
    expect(result.past[0]).toEqual(original)
    expect(result.future).toEqual([])
    expect(layoutReducer(result, { type: 'history/undo' }).present).toEqual(original)
  })
})

import { INTERFACE_STORAGE_KEY, createDefaultInterfaceDocument, validateInterfaceDocument } from './schema'
import type { InterfaceDocumentV1, RegistryIds, ValidationResult } from './schema'

export const serializeLayout = (document: InterfaceDocumentV1): string => JSON.stringify({
  version: document.version,
  themeId: document.themeId,
  screens: Object.fromEntries(Object.entries(document.screens).map(([screenId, screen]) => [
    screenId,
    {
      columns: screen.columns,
      rows: screen.rows,
      items: screen.items.map((item) => ({
        id: item.id,
        kind: item.kind,
        definitionId: item.definitionId,
        ...(item.binding ? { binding: { kind: item.binding.kind, id: item.binding.id } } : {}),
        parentId: item.parentId,
        x: item.x,
        y: item.y,
        width: item.width,
        height: item.height,
        zIndex: item.zIndex,
        hidden: item.hidden,
      })),
    },
  ])),
}, null, 2)

export const parseLayout = (text: string, ids: RegistryIds): ValidationResult => {
  try {
    return validateInterfaceDocument(JSON.parse(text) as unknown, ids)
  } catch {
    return { success: false, error: 'Некорректная структура файла интерфейса' }
  }
}

export const loadLayout = (storage: Storage, ids: RegistryIds): { document: InterfaceDocumentV1; error: string | null } => {
  try {
    const text = storage.getItem(INTERFACE_STORAGE_KEY)
    if (text === null) return { document: createDefaultInterfaceDocument(), error: null }
    const result = parseLayout(text, ids)
    return result.success
      ? { document: result.document, error: null }
      : { document: createDefaultInterfaceDocument(), error: result.error }
  } catch {
    return { document: createDefaultInterfaceDocument(), error: 'Не удалось прочитать сохранённый интерфейс' }
  }
}

export const saveLayout = (storage: Storage, document: InterfaceDocumentV1): { error: string | null } => {
  try {
    storage.setItem(INTERFACE_STORAGE_KEY, serializeLayout(document))
    return { error: null }
  } catch {
    return { error: 'Изменения сохранены только в текущей сессии' }
  }
}

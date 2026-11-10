import { commandRegistry } from './commands'
import type { CommandId } from './commands'
import { panelRegistry } from './panels'
import type { LayoutItemKind } from './schema'

export interface MinimumSize {
  minWidth: number
  minHeight: number
}

const fallbackMinimum: MinimumSize = { minWidth: 1, minHeight: 1 }

/** Single runtime source for every renderer, reducer, inspector, and validator. */
export const getRegisteredMinimumSize = (
  kind: LayoutItemKind,
  definitionId: string,
): MinimumSize => {
  const definition = kind === 'panel'
    ? panelRegistry[definitionId]
    : commandRegistry[definitionId as CommandId]
  return definition
    ? { minWidth: definition.minWidth, minHeight: definition.minHeight }
    : fallbackMinimum
}

export const isCompatibleCommandPanel = (definitionId: string, panelDefinitionId: string): boolean => (
  commandRegistry[definitionId as CommandId]?.compatiblePanels.includes(panelDefinitionId) ?? false
)

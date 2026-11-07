import { bindingRegistry, commandRegistry } from './commands'
import { panelRegistry } from './panels'
import { getRegisteredMinimumSize } from './registryConstraints'
import { createDefaultInterfaceDocument } from './schema'
import type { RegistryIds, ThemeId } from './schema'

const defaults = createDefaultInterfaceDocument()

export const registryIds: RegistryIds = {
  screens: new Set(Object.keys(defaults.screens)),
  panels: new Set(Object.keys(panelRegistry)),
  commands: new Set(Object.keys(commandRegistry)),
  bindings: new Set(bindingRegistry.map(({ definitionId, binding }) => `${definitionId}:${binding.kind}:${binding.id}`)),
  commandPanels: Object.fromEntries(Object.values(commandRegistry).map((definition) => [definition.id, definition.compatiblePanels])),
  themes: new Set<ThemeId>(['tactical', 'minimal']),
  dynamicDefinitions: new Set(bindingRegistry.map(({ definitionId }) => definitionId)),
  minSizes: Object.fromEntries([
    ...Object.values(panelRegistry).map((definition) => [`panel:${definition.id}`, getRegisteredMinimumSize('panel', definition.id)]),
    ...Object.values(commandRegistry).map((definition) => [`command:${definition.id}`, getRegisteredMinimumSize('command', definition.id)]),
  ]),
}

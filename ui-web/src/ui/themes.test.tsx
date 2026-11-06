import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import indexSource from '../index.css?raw'
import appSource from '../App.css?raw'
import shipBlueprintSource from '../components/planet/ShipBlueprint.tsx?raw'
import editorSource from '../styles/editor.css?raw'
import overlaysSource from '../styles/overlays.css?raw'
import planetSource from '../styles/planet.css?raw'
import spaceSource from '../styles/space.css?raw'
import minimalSource from '../themes/minimal.css?raw'
import tacticalSource from '../themes/tactical.css?raw'
import { LayoutRenderer } from './LayoutRenderer'
import { useInterface } from './InterfaceContext'
import { createDefaultInterfaceDocument } from './schema'
import type { InterfaceDocumentV1 } from './schema'
import { InterfaceTestHarness } from './testHarness'

afterEach(cleanup)

function ThemeProbe() {
  const { state } = useInterface()
  return (
    <output
      data-testid="theme-probe"
      data-document={JSON.stringify(state.present)}
      data-past={JSON.stringify(state.past)}
      data-future={JSON.stringify(state.future)}
    />
  )
}

const probe = () => {
  const element = screen.getByTestId('theme-probe')
  return {
    document: JSON.parse(element.getAttribute('data-document') ?? '{}') as InterfaceDocumentV1,
    past: element.getAttribute('data-past'),
    future: element.getAttribute('data-future'),
  }
}

describe('interface theme selection', () => {
  it('changes only the theme without resetting customized geometry or history', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const initialDocument = createDefaultInterfaceDocument()
    const mapItem = initialDocument.screens.space.items.find((item) => item.definitionId === 'space.map')
    if (!mapItem) throw new Error('Expected the default space.map item')
    mapItem.x += 1
    render(
      <InterfaceTestHarness initialDocument={initialDocument} initialEditing withEditor dispatch={dispatch} screenId="space">
        {(context) => <>
          <LayoutRenderer screenId="space" workspace="hud" context={context} />
          <ThemeProbe />
        </>}
      </InterfaceTestHarness>,
    )
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    await user.keyboard('{ArrowRight}')
    const before = probe()
    const beforeLayout = screen.getByTestId('layout-space').getAttribute('data-layout')

    await user.selectOptions(screen.getByLabelText('Тема интерфейса'), 'minimal')

    expect(screen.getByTestId('game-shell')).toHaveAttribute('data-theme', 'minimal')
    expect(screen.getByTestId('layout-space')).toHaveAttribute('data-layout', beforeLayout)
    const after = probe()
    expect(after.document.themeId).toBe('minimal')
    expect(after.document.screens).toEqual(before.document.screens)
    expect(after.past).toBe(before.past)
    expect(after.future).toBe(before.future)
    expect(dispatch).not.toHaveBeenCalled()
  })

  it.each(['space', 'planet', 'map', 'communication', 'scan', 'prices', 'pilotTrade'])(
    'applies the selected minimal theme to the %s canonical screen',
    (screenId) => {
      const initialDocument = { ...createDefaultInterfaceDocument(), themeId: 'minimal' as const }
      render(<InterfaceTestHarness initialDocument={initialDocument} dispatch={vi.fn()} screenId={screenId} />)
      expect(screen.getByTestId('game-shell')).toHaveAttribute('data-theme', 'minimal')
      expect(screen.getByTestId(`layout-${screenId}`)).toBeInTheDocument()
    },
  )
})

describe('semantic theme tokens', () => {
  it('defines both token sets and keeps feature colors semantic', () => {
    const requiredTokens = [
      'surface-page', 'surface-panel', 'surface-raised',
      'text-primary', 'text-secondary', 'text-muted',
      'border-default', 'border-active',
      'accent-primary', 'accent-resource', 'accent-danger', 'accent-success',
      'radius-panel', 'radius-control', 'space-panel', 'space-control',
      'type-label-tracking', 'type-label-transform', 'type-heading-leading', 'type-copy-leading',
      'focus-ring', 'disabled-opacity',
      'shadow-utility', 'shadow-radial', 'radial-halo',
      'blueprint-fill-core', 'blueprint-fill-face',
      'blueprint-stroke-core', 'blueprint-stroke-face',
    ]
    for (const token of requiredTokens) {
      expect(tacticalSource).toContain(`--${token}:`)
      expect(minimalSource).toContain(`--${token}:`)
    }
    expect(indexSource).toContain("@import './themes/tactical.css'")
    expect(indexSource).toContain("@import './themes/minimal.css'")

    for (const source of [spaceSource, planetSource, overlaysSource, editorSource, appSource, shipBlueprintSource]) {
      expect(source).not.toMatch(/#[\da-f]{3,8}\b|rgba?\(|oklch\(|var\(--(?:navy|cyan|amber|red|green)-|var\(--text-(?:100|300|500)\b|:\s*(?:white|black)\b/i)
    }
  })

  it('uses the approved B8 green palette without changing minimal', () => {
    expect(tacticalSource).toContain('--accent-primary: #b7f36b;')
    expect(tacticalSource).toContain('--surface-page: #0d100c;')
    expect(tacticalSource).toContain('--surface-scene: #0b0e0a;')
    expect(tacticalSource).toContain('--radius-panel: 5px;')
    expect(tacticalSource).toContain('--radius-control: 3px;')
    expect(minimalSource).toContain('--accent-primary: #175fcc;')
  })

  it('loads the B8 space skin after the base geometry', () => {
    expect(appSource.indexOf("@import './styles/space.css';")).toBeGreaterThanOrEqual(0)
    expect(appSource.indexOf("@import './styles/space.css';")).toBeLessThan(
      appSource.indexOf("@import './styles/space-b8.css';"),
    )
  })

  it('keeps tactical compact and gives minimal calmer live spacing and typography', () => {
    const tacticalValues = [
      '--space-panel: 18px;', '--space-control: 8px;',
      '--type-label-tracking: .13em;', '--type-label-transform: uppercase;',
      '--type-heading-leading: 1.25;', '--type-copy-leading: 1.55;',
    ]
    const minimalValues = [
      '--space-panel: 20px;', '--space-control: 10px;',
      '--type-label-tracking: .04em;', '--type-label-transform: none;',
      '--type-heading-leading: 1.35;', '--type-copy-leading: 1.65;',
    ]
    for (const declaration of tacticalValues) expect(tacticalSource).toContain(declaration)
    for (const declaration of minimalValues) expect(minimalSource).toContain(declaration)

    expect(spaceSource).toContain('letter-spacing: var(--type-label-tracking);')
    expect(spaceSource).toContain('text-transform: var(--type-label-transform);')
    expect(spaceSource).toContain('gap: var(--space-control);')
    expect(planetSource).toContain('padding: var(--space-panel);')
    expect(planetSource).toContain('line-height: var(--type-heading-leading);')
    expect(planetSource).toContain('line-height: var(--type-copy-leading);')
    expect(overlaysSource).toContain('line-height: var(--type-heading-leading);')
    expect(overlaysSource).toContain('text-transform: var(--type-label-transform);')
    expect(overlaysSource).toContain('gap: var(--space-control);')
    expect(editorSource).toContain('gap: var(--space-control);')
  })
})

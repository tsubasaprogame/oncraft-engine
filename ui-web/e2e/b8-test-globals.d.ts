export {}

interface B8TestConfig {
  content: {
    spaceObjects: unknown[]
    [key: string]: unknown
  }
  modes: Record<string, {
    socialDialogueHeight: number
    [key: string]: unknown
  }>
  text: {
    space: {
      courseHint: string
      [key: string]: unknown
    }
    [key: string]: unknown
  }
  [key: string]: unknown
}

interface B8TestSettings {
  config: B8TestConfig
  [key: string]: unknown
}

interface B8TestRendererDiagnostics {
  programLinked: boolean
  glError: number
  drawCalls: number
  [key: string]: unknown
}

interface B8TestRenderer {
  resize(width: number, height: number, dpr: number): void
  render(frame: { time: number; regions: Array<Record<string, unknown>> }): void
  diagnostics(): B8TestRendererDiagnostics
  dispose(): void
}

interface B8TestAnimationDebug {
  active: boolean
  lastError: string
  rafActive: boolean
  dpr: number
  regionCount: number
  openPanels: number
  connectorCount: number
  pulseCount: number
  frameCount: number
  [key: string]: unknown
}

declare global {
  interface Window {
    B8WebGLRenderer: {
      create(options: { canvas: HTMLCanvasElement; onError: (message: string) => void }): B8TestRenderer
    }
    B8RaceAnimationModel: {
      EFFECT_IDS: Record<string, number>
    }
    B8UIConfig: {
      hudMaterials: Record<string, Record<string, string>>
    }
    B8UI: {
      apply(overrides: Record<string, unknown>): B8TestSettings
      get(): B8TestSettings
      reset(): void
      exportSettings(): string
      importSettings(value: string): void
    }
    b8RaceAnimation: {
      debug(): B8TestAnimationDebug
      renderAt(time: number): void
      openPanel(id: string, time: number): void
      heatConnector(id: string, time: number): void
      destroy(): void
    }
    openBuilding(id: string): void
    closeBuilding(): void
    toggleBuilding(id: string): void
    enterSpace(): void
    landOnEarth(): void
    setCityActive(id: string): void
    setB8EditorMode(enabled: boolean): void
    changeB8Palette(scene: string, race: string): void
    b8RgbToken(token: string): string
    b8CanvasColor(token: string, alpha: number): string
    shipInventory: unknown
    __hudTestPointerId: number
    __restoreB8Context(): void
  }

  function openBuilding(id: string): void
  function toggleGalaxyView(mode: string): void
  function selectSystem(id: string): void
  function toggleJournalTracking(id: string): void
  function buildGalaxyRoute(): void
  function galaxyRouteSegmentsHtml(segments: Array<{ from: string; to: string; fuel: number; jumps: number }>): string

  const portState: { credits: number }
  const selectedSystem: string
  const galaxyHitPoints: Array<{ id: string; x: number; y: number }>
  const galaxyDrag: { active: boolean }
  const galaxyRotation: { yaw: number; pitch: number }
  const galaxyFlatCamera: { x: number; y: number }
  const galaxyCamera: { x: number; y: number; z: number }
  const galaxySystems: Array<{ systemId: string; mapX: number; mapY: number }>
  const galaxyMorphProgress: number
  const galaxyRoute: {
    target: string
    building: boolean
    progress: number
    nodes: string[]
    segments: Array<{ fuel: number; jumps: number }>
  }
}

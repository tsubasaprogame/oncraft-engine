// Постоянные изменения редактируются здесь; временные правки — через B8UI.apply().
(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8UIConfig = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  function palette(label, icon, accent, strong, rgb, bg, panel, raised, ink, muted, line, shade) {
    return Object.freeze({
      label,
      icon,
      tokens: Object.freeze({
        '--accent': accent,
        '--accent-strong': strong,
        '--accent-rgb': rgb,
        '--bg': bg,
        '--panel': panel,
        '--panel-raised': raised,
        '--ink': ink,
        '--muted': muted,
        '--line': line,
        '--scene-shade': shade,
        '--danger': '#E87878',
      }),
    })
  }

  const palettes = Object.freeze({
    human: palette('Люди · синий', 'assets/races/icons/v1/human.svg', '#5DA9E9', '#8CC7F5', '93 169 233', '#0B1118', '#101923', '#142231', '#EAF2F8', '#8C9CAE', '#D5E8F522', '#07101B'),
    reglane: palette('Регланы · медь', 'assets/races/icons/v1/reglane.svg', '#E69B63', '#F2BC91', '230 155 99', '#120F0C', '#1B1612', '#251D17', '#F3ECE6', '#A99A8E', '#F1DFCF22', '#120C08'),
    ksi: palette('Кси · зелёный', 'assets/races/icons/v1/ksi.svg', '#82D46E', '#ACE69E', '130 212 110', '#0C110C', '#121A13', '#19241A', '#EDF3EA', '#93A48F', '#DDEDDA22', '#081109'),
    morn: palette('Морн · лаванда', 'assets/races/icons/v1/morn.svg', '#B7B7F2', '#D5D5FA', '183 183 242', '#100F17', '#181722', '#211F2E', '#F0EFF8', '#A19FB5', '#E4E3F522', '#0D0B17'),
    tikhie: palette('Тихие · жёлтый', 'assets/races/icons/v1/tikhie.svg', '#E8CE62', '#F4DF91', '232 206 98', '#12110B', '#1B1A12', '#252319', '#F3F0E4', '#AAA58D', '#EEE7CC22', '#121006'),
    kovanye: palette('Кованые · красный', 'assets/races/icons/v1/kovanye.svg', '#E46F61', '#F0988D', '228 111 97', '#130D0C', '#1D1412', '#281B18', '#F4EAE7', '#AC9892', '#F0DAD522', '#150A08'),
    'classic-green': palette('B8 · прежний зелёный', '', '#B7F36B', '#D3FA9D', '183 243 107', '#0D100C', '#10170F', '#142014', '#EDF2E9', '#8D988A', '#EDF2E922', '#071008'),
  })

  return Object.freeze({
    version: 1,
    paletteAuto: Object.freeze({
      label: 'Автоматически',
      swatch: 'linear-gradient(135deg,#5DA9E9,#B7F36B)',
    }),
    palettes,
    spaceTokens: Object.freeze({
      '--space-bg': 'var(--bg)',
      '--space-haze-primary': 'color-mix(in srgb,var(--accent) 18%,var(--bg))',
      '--space-haze-secondary': 'color-mix(in srgb,var(--accent) 8%,var(--bg))',
      '--space-metal-light': 'color-mix(in srgb,var(--ink) 82%,var(--accent))',
      '--space-metal-mid': 'color-mix(in srgb,var(--muted) 78%,var(--accent))',
      '--space-metal-dark': 'color-mix(in srgb,var(--bg) 82%,var(--accent))',
      '--space-ship-hull': 'color-mix(in srgb,var(--panel-raised) 82%,var(--accent))',
      '--space-ship-shadow': 'color-mix(in srgb,var(--bg) 88%,var(--accent))',
      '--space-ship-glass': 'color-mix(in srgb,var(--muted) 72%,var(--accent))',
    }),
    hudTokens: Object.freeze({
      '--hud-edge-dark': 'color-mix(in srgb,var(--bg) 82%,var(--accent))',
      '--hud-edge-mid': 'color-mix(in srgb,var(--muted) 46%,var(--accent))',
      '--hud-edge-light': 'color-mix(in srgb,var(--accent-strong) 56%,var(--ink))',
      '--hud-surface': 'linear-gradient(180deg,color-mix(in srgb,var(--panel-raised) 92%,var(--accent)),color-mix(in srgb,var(--panel) 96%,var(--bg)))',
      '--hud-inset': 'rgb(var(--accent-rgb)/.13)',
      '--hud-shadow': '0 10px 28px rgb(0 0 0/.42)',
    }),
    hudMaterials: Object.freeze({
      human: Object.freeze({
        '--hud-texture': 'repeating-linear-gradient(0deg,rgb(255 255 255/.018) 0 1px,transparent 1px 3px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent-strong) 42%,var(--muted))',
        '--hud-corner-radius': '4px',
      }),
      reglane: Object.freeze({
        '--hud-texture': 'radial-gradient(circle at 18% 0,rgb(var(--accent-rgb)/.12),transparent 42%),repeating-linear-gradient(135deg,rgb(255 255 255/.018) 0 2px,transparent 2px 5px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 64%,var(--ink))',
        '--hud-corner-radius': '6px',
      }),
      ksi: Object.freeze({
        '--hud-texture': 'radial-gradient(ellipse at 50% 0,rgb(var(--accent-rgb)/.14),transparent 58%),repeating-linear-gradient(60deg,transparent 0 11px,rgb(var(--accent-rgb)/.035) 12px 13px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 58%,var(--panel-raised))',
        '--hud-corner-radius': '10px 3px',
      }),
      morn: Object.freeze({
        '--hud-texture': 'linear-gradient(115deg,rgb(255 255 255/.055),transparent 32%,rgb(var(--accent-rgb)/.05) 66%,transparent)',
        '--hud-rim': 'color-mix(in srgb,var(--accent-strong) 68%,var(--ink))',
        '--hud-corner-radius': '7px',
      }),
      tikhie: Object.freeze({
        '--hud-texture': 'repeating-linear-gradient(90deg,rgb(255 255 255/.014) 0 1px,transparent 1px 4px),linear-gradient(180deg,rgb(var(--accent-rgb)/.045),transparent)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 48%,var(--muted))',
        '--hud-corner-radius': '3px',
      }),
      kovanye: Object.freeze({
        '--hud-texture': 'repeating-linear-gradient(135deg,rgb(0 0 0/.07) 0 3px,transparent 3px 7px),radial-gradient(circle at 50% 0,rgb(var(--accent-rgb)/.09),transparent 58%)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 52%,var(--muted))',
        '--hud-corner-radius': '2px',
      }),
      'classic-green': Object.freeze({
        '--hud-texture': 'repeating-linear-gradient(0deg,rgb(var(--accent-rgb)/.025) 0 1px,transparent 1px 4px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 45%,var(--muted))',
        '--hud-corner-radius': '4px',
      }),
    }),
    motion: Object.freeze({ pressMs: 100, hoverMs: 140, panelMs: 200, staggerMs: 28 }),
    defaults: Object.freeze({ socialDialogueHeight: 190 }),
    modes: Object.freeze({
      space: Object.freeze({ enterDurationMs: 240 }),
      city: Object.freeze({ dockGap: 5 }),
      bar: Object.freeze({}),
      government: Object.freeze({}),
    }),
    text: Object.freeze({
      common: Object.freeze({
        menu: 'Меню', settings: 'Настройки', general: 'Общие', graphics: 'Графика', audio: 'Звук',
      }),
      space: Object.freeze({
        sceneLabel: 'Космос, окрестности Земли',
        freeFlight: 'Свободный полёт',
        courseHint: 'ЛКМ по пространству или объекту — проложить курс.',
        bearing: 'КУРС 042 · СЕКТОР 07',
        takeoff: 'На орбиту ↑', land: 'К Земле ↓',
        endTurn: 'Завершить ход', skipTurn: 'Пропустить ход',
        earth: 'Земля', earthKind: 'Планета · Содружество',
        meridian: '«Меридиан»', meridianKind: 'Торговое судно',
        warden: 'Страж-7', wardenKind: 'Патрульный корвет',
      }),
    }),
    content: Object.freeze({
      spaceObjects: Object.freeze([
        Object.freeze({ id: 'earth', type: 'planet', labelKey: 'space.earth', kindKey: 'space.earthKind', distanceKm: 12400, position: Object.freeze({ x: 1115, y: 185 }), action: 'select-space-target', hull: 0, maxHull: 0 }),
        Object.freeze({ id: 'meridian', type: 'trader', labelKey: 'space.meridian', kindKey: 'space.meridianKind', distanceKm: 8240, position: Object.freeze({ x: 360, y: 235 }), action: 'select-space-target', hull: 64, maxHull: 80 }),
        Object.freeze({ id: 'warden', type: 'patrol', labelKey: 'space.warden', kindKey: 'space.wardenKind', distanceKm: 5780, position: Object.freeze({ x: 730, y: 155 }), action: 'select-space-target', hull: 82, maxHull: 100 }),
      ]),
    }),
  })
})

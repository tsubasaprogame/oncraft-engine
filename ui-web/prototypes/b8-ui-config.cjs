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
    sceneTokens: Object.freeze({
      '--scene-city-haze': 'linear-gradient(180deg,rgb(var(--accent-rgb)/.025),transparent 38%,rgb(0 0 0/.16))',
      '--scene-city-vignette': 'radial-gradient(ellipse at 52% 42%,transparent 48%,rgb(0 0 0/.24) 100%)',
      '--scene-social-vignette': 'radial-gradient(ellipse at 50% 42%,transparent 46%,rgb(0 0 0/.28) 100%)',
      '--scene-social-actor-filter': 'saturate(.94) contrast(1.055) brightness(.96) drop-shadow(0 9px 6px rgb(0 0 0/.46))',
      '--scene-social-layer-filter': 'saturate(.98) contrast(1.025)',
      '--scene-star-dim': '#8295A8',
      '--scene-star-bright': '#E4EEF8',
      '--scene-planet-ocean-light': '#86AAA6',
      '--scene-planet-ocean-mid': '#355F63',
      '--scene-planet-ocean-dark': '#071C25',
      '--scene-planet-land': '#718B78',
      '--scene-planet-atmosphere': '#A5D4D5',
      '--scene-planet-cloud': '#D8E4E2',
      '--scene-planet-night': '#02070C',
      '--scene-planet-city-light': '#D9BD77',
      '--scene-ship-highlight': 'color-mix(in srgb,var(--ink) 92%,var(--accent))',
      '--scene-ship-seam': 'color-mix(in srgb,var(--bg) 55%,var(--muted))',
      '--scene-ship-engine': 'var(--accent-strong)',
      '--scene-ship-shadow': 'rgb(0 0 0/.48)',
    }),
    hudTokens: Object.freeze({
      '--hud-edge-dark': 'color-mix(in srgb,var(--bg) 82%,var(--accent))',
      '--hud-edge-mid': 'color-mix(in srgb,var(--muted) 46%,var(--accent))',
      '--hud-edge-light': 'color-mix(in srgb,var(--accent-strong) 56%,var(--ink))',
      '--hud-surface': 'linear-gradient(180deg,color-mix(in srgb,var(--panel-raised) 92%,var(--accent)),color-mix(in srgb,var(--panel) 96%,var(--bg)))',
      '--hud-inset': 'rgb(var(--accent-rgb)/.13)',
      '--hud-shadow': '0 10px 28px rgb(0 0 0/.42)',
      '--hud-steel-rgb': '72 78 84',
      '--hud-brass-rgb': '154 116 70',
      '--hud-recess-rgb': '5 7 9',
    }),
    hudMaterials: Object.freeze({
      human: Object.freeze({
        '--hud-texture': 'repeating-linear-gradient(0deg,rgb(255 255 255/.018) 0 1px,transparent 1px 3px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent-strong) 42%,var(--muted))',
        '--hud-corner-radius': '4px',
        '--hud-inner-rim': 'rgb(var(--accent-rgb)/.16)',
        '--hud-bevel': 'linear-gradient(105deg,rgb(255 255 255/.045),transparent 24%,transparent 76%,rgb(0 0 0/.1))',
        '--hud-ornament': 'radial-gradient(circle at 6px 6px,var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px),radial-gradient(circle at calc(100% - 6px) 6px,var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px),radial-gradient(circle at 6px calc(100% - 6px),var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px),radial-gradient(circle at calc(100% - 6px) calc(100% - 6px),var(--hud-edge-light) 0 1px,var(--hud-rim) 1.2px 2px,transparent 2.4px)',
      }),
      reglane: Object.freeze({
        '--hud-texture': 'radial-gradient(circle at 18% 0,rgb(var(--accent-rgb)/.12),transparent 42%),repeating-linear-gradient(135deg,rgb(255 255 255/.018) 0 2px,transparent 2px 5px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 64%,var(--ink))',
        '--hud-corner-radius': '6px',
        '--hud-inner-rim': 'rgb(var(--accent-rgb)/.22)',
        '--hud-bevel': 'linear-gradient(125deg,rgb(255 255 255/.07),transparent 19%,transparent 72%,rgb(0 0 0/.16))',
        '--hud-ornament': 'linear-gradient(135deg,var(--hud-edge-light) 0 1px,transparent 1.5px) left top/13px 13px no-repeat,linear-gradient(225deg,var(--hud-edge-light) 0 1px,transparent 1.5px) right top/13px 13px no-repeat,linear-gradient(45deg,var(--hud-rim) 0 1px,transparent 1.5px) left bottom/13px 13px no-repeat,linear-gradient(315deg,var(--hud-rim) 0 1px,transparent 1.5px) right bottom/13px 13px no-repeat',
      }),
      ksi: Object.freeze({
        '--hud-texture': 'radial-gradient(ellipse at 50% 0,rgb(var(--accent-rgb)/.14),transparent 58%),repeating-linear-gradient(60deg,transparent 0 11px,rgb(var(--accent-rgb)/.035) 12px 13px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 58%,var(--panel-raised))',
        '--hud-corner-radius': '10px 3px',
        '--hud-inner-rim': 'rgb(var(--accent-rgb)/.2)',
        '--hud-bevel': 'linear-gradient(80deg,rgb(var(--accent-rgb)/.075),transparent 28%,transparent 70%,rgb(0 0 0/.12))',
        '--hud-ornament': 'radial-gradient(ellipse 9px 3px at 3px 4px,rgb(var(--accent-rgb)/.42),transparent 72%),radial-gradient(ellipse 9px 3px at calc(100% - 3px) 4px,rgb(var(--accent-rgb)/.42),transparent 72%),radial-gradient(ellipse 3px 9px at 4px calc(100% - 3px),var(--hud-rim),transparent 72%),radial-gradient(ellipse 3px 9px at calc(100% - 4px) calc(100% - 3px),var(--hud-rim),transparent 72%)',
      }),
      morn: Object.freeze({
        '--hud-texture': 'linear-gradient(115deg,rgb(255 255 255/.055),transparent 32%,rgb(var(--accent-rgb)/.05) 66%,transparent)',
        '--hud-rim': 'color-mix(in srgb,var(--accent-strong) 68%,var(--ink))',
        '--hud-corner-radius': '7px',
        '--hud-inner-rim': 'rgb(var(--accent-rgb)/.24)',
        '--hud-bevel': 'linear-gradient(115deg,rgb(255 255 255/.065),transparent 31%,rgb(var(--accent-rgb)/.035) 67%,rgb(0 0 0/.08))',
        '--hud-ornament': 'radial-gradient(circle at 7px 7px,rgb(var(--accent-rgb)/.5) 0 1px,rgb(var(--accent-rgb)/.12) 2px 4px,transparent 5px),radial-gradient(circle at calc(100% - 7px) 7px,rgb(var(--accent-rgb)/.5) 0 1px,rgb(var(--accent-rgb)/.12) 2px 4px,transparent 5px),radial-gradient(circle at 7px calc(100% - 7px),var(--hud-rim) 0 1px,transparent 3px),radial-gradient(circle at calc(100% - 7px) calc(100% - 7px),var(--hud-rim) 0 1px,transparent 3px)',
      }),
      tikhie: Object.freeze({
        '--hud-texture': 'repeating-linear-gradient(90deg,rgb(255 255 255/.014) 0 1px,transparent 1px 4px),linear-gradient(180deg,rgb(var(--accent-rgb)/.045),transparent)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 48%,var(--muted))',
        '--hud-corner-radius': '3px',
        '--hud-inner-rim': 'rgb(var(--accent-rgb)/.14)',
        '--hud-bevel': 'linear-gradient(90deg,rgb(255 255 255/.035),transparent 15%,transparent 85%,rgb(0 0 0/.09))',
        '--hud-ornament': 'linear-gradient(90deg,var(--hud-rim) 0 8px,transparent 8px) left 4px top 4px/8px 1px no-repeat,linear-gradient(90deg,transparent 0,var(--hud-rim) 0 8px) right 4px top 4px/8px 1px no-repeat,linear-gradient(90deg,var(--hud-rim) 0 8px,transparent 8px) left 4px bottom 4px/8px 1px no-repeat,linear-gradient(90deg,transparent 0,var(--hud-rim) 0 8px) right 4px bottom 4px/8px 1px no-repeat',
      }),
      kovanye: Object.freeze({
        '--hud-steel-rgb': '47 51 56',
        '--hud-brass-rgb': '164 119 66',
        '--hud-recess-rgb': '5 5 6',
        '--hud-edge-dark': 'rgb(var(--hud-recess-rgb)/.94)',
        '--hud-edge-light': 'rgb(var(--hud-steel-rgb)/.9)',
        '--hud-inset': 'rgb(var(--hud-brass-rgb)/.3)',
        '--hud-texture': 'repeating-linear-gradient(97deg,rgb(255 255 255/.012) 0 1px,transparent 1px 4px),radial-gradient(ellipse at 50% 0,rgb(var(--hud-steel-rgb)/.2),transparent 62%),linear-gradient(180deg,rgb(var(--hud-recess-rgb)/.08),rgb(var(--hud-recess-rgb)/.34))',
        '--hud-rim': 'rgb(var(--hud-brass-rgb)/.68)',
        '--hud-corner-radius': '2px',
        '--hud-inner-rim': 'rgb(var(--hud-brass-rgb)/.42)',
        '--hud-bevel': 'linear-gradient(180deg,rgb(var(--hud-steel-rgb)/.32),transparent 18%,transparent 72%,rgb(var(--hud-recess-rgb)/.52)),linear-gradient(90deg,rgb(255 255 255/.035),transparent 12%,transparent 88%,rgb(0 0 0/.32))',
        '--hud-ornament': 'radial-gradient(circle at 6px 6px,rgb(var(--hud-brass-rgb)/.9) 0 1px,rgb(var(--hud-recess-rgb)/.95) 1.4px 2.6px,rgb(var(--hud-steel-rgb)/.55) 2.8px 3.2px,transparent 3.5px),radial-gradient(circle at calc(100% - 6px) 6px,rgb(var(--hud-brass-rgb)/.9) 0 1px,rgb(var(--hud-recess-rgb)/.95) 1.4px 2.6px,rgb(var(--hud-steel-rgb)/.55) 2.8px 3.2px,transparent 3.5px),linear-gradient(45deg,transparent 44%,rgb(var(--hud-brass-rgb)/.62) 45% 49%,rgb(var(--hud-recess-rgb)/.8) 50% 54%,transparent 55%) left bottom/15px 15px no-repeat,linear-gradient(135deg,transparent 44%,rgb(var(--hud-brass-rgb)/.62) 45% 49%,rgb(var(--hud-recess-rgb)/.8) 50% 54%,transparent 55%) right bottom/15px 15px no-repeat',
      }),
      'classic-green': Object.freeze({
        '--hud-texture': 'repeating-linear-gradient(0deg,rgb(var(--accent-rgb)/.025) 0 1px,transparent 1px 4px)',
        '--hud-rim': 'color-mix(in srgb,var(--accent) 45%,var(--muted))',
        '--hud-corner-radius': '4px',
        '--hud-inner-rim': 'rgb(var(--accent-rgb)/.13)',
        '--hud-bevel': 'linear-gradient(100deg,rgb(255 255 255/.035),transparent 27%,transparent 78%,rgb(0 0 0/.08))',
        '--hud-ornament': 'radial-gradient(circle at 5px 5px,var(--hud-rim) 0 1px,transparent 1.5px),radial-gradient(circle at calc(100% - 5px) 5px,var(--hud-rim) 0 1px,transparent 1.5px),radial-gradient(circle at 5px calc(100% - 5px),var(--hud-rim) 0 1px,transparent 1.5px),radial-gradient(circle at calc(100% - 5px) calc(100% - 5px),var(--hud-rim) 0 1px,transparent 1.5px)',
      }),
    }),
    motion: Object.freeze({ pressMs: 100, hoverMs: 140, panelMs: 200, staggerMs: 28 }),
    appearance: Object.freeze({ frame: 'auto', motion: 'auto', reducedMotion: false, raceAnimation: false }),
    motionPresets: Object.freeze({
      human: Object.freeze({ label: 'Люди · точный импульс', tokens: Object.freeze({
        '--b8-motion-press': '100ms', '--b8-motion-hover': '140ms', '--b8-motion-panel': '200ms', '--b8-motion-stagger': '28ms',
        '--hud-motion-ease': 'cubic-bezier(.2,.75,.25,1)', '--hud-enter-x': '0px', '--hud-enter-y': '6px', '--hud-enter-scale': '1',
        '--hud-exit-x': '0px', '--hud-exit-y': '4px', '--hud-exit-scale': '1', '--hud-control-y': '3px', '--hud-context-scale': '1.015',
      }) }),
      reglane: Object.freeze({ label: 'Регланы · медный разгон', tokens: Object.freeze({
        '--b8-motion-press': '120ms', '--b8-motion-hover': '170ms', '--b8-motion-panel': '260ms', '--b8-motion-stagger': '24ms',
        '--hud-motion-ease': 'cubic-bezier(.22,.68,.28,1)', '--hud-enter-x': '-7px', '--hud-enter-y': '2px', '--hud-enter-scale': '.992',
        '--hud-exit-x': '5px', '--hud-exit-y': '2px', '--hud-exit-scale': '.996', '--hud-control-y': '2px', '--hud-context-scale': '1.01',
      }) }),
      ksi: Object.freeze({ label: 'Кси · выращивание формы', tokens: Object.freeze({
        '--b8-motion-press': '110ms', '--b8-motion-hover': '180ms', '--b8-motion-panel': '320ms', '--b8-motion-stagger': '42ms',
        '--hud-motion-ease': 'cubic-bezier(.16,.84,.3,1)', '--hud-enter-x': '0px', '--hud-enter-y': '10px', '--hud-enter-scale': '.975',
        '--hud-exit-x': '0px', '--hud-exit-y': '8px', '--hud-exit-scale': '.982', '--hud-control-y': '6px', '--hud-context-scale': '1.022',
      }) }),
      morn: Object.freeze({ label: 'Морн · мягкое почкование', tokens: Object.freeze({
        '--b8-motion-press': '130ms', '--b8-motion-hover': '190ms', '--b8-motion-panel': '280ms', '--b8-motion-stagger': '32ms',
        '--hud-motion-ease': 'cubic-bezier(.3,.7,.2,1)', '--hud-enter-x': '0px', '--hud-enter-y': '3px', '--hud-enter-scale': '1.006',
        '--hud-exit-x': '0px', '--hud-exit-y': '2px', '--hud-exit-scale': '1.004', '--hud-control-y': '2px', '--hud-context-scale': '.992',
      }) }),
      tikhie: Object.freeze({ label: 'Тихие · герметичный контур', tokens: Object.freeze({
        '--b8-motion-press': '80ms', '--b8-motion-hover': '120ms', '--b8-motion-panel': '180ms', '--b8-motion-stagger': '16ms',
        '--hud-motion-ease': 'cubic-bezier(.4,0,.2,1)', '--hud-enter-x': '0px', '--hud-enter-y': '0px', '--hud-enter-scale': '.994',
        '--hud-exit-x': '0px', '--hud-exit-y': '0px', '--hud-exit-scale': '.996', '--hud-control-y': '0px', '--hud-context-scale': '1.006',
      }) }),
      kovanye: Object.freeze({ label: 'Кованые · кузнечный удар', tokens: Object.freeze({
        '--b8-motion-press': '70ms', '--b8-motion-hover': '100ms', '--b8-motion-panel': '150ms', '--b8-motion-stagger': '12ms',
        '--hud-motion-ease': 'cubic-bezier(.2,.9,.3,1)', '--hud-enter-x': '0px', '--hud-enter-y': '4px', '--hud-enter-scale': '.985',
        '--hud-exit-x': '0px', '--hud-exit-y': '-2px', '--hud-exit-scale': '.99', '--hud-control-y': '3px', '--hud-context-scale': '1.012',
      }) }),
      'classic-green': Object.freeze({ label: 'B8 · сдержанный импульс', tokens: Object.freeze({
        '--b8-motion-press': '90ms', '--b8-motion-hover': '130ms', '--b8-motion-panel': '220ms', '--b8-motion-stagger': '20ms',
        '--hud-motion-ease': 'cubic-bezier(.25,.7,.3,1)', '--hud-enter-x': '0px', '--hud-enter-y': '4px', '--hud-enter-scale': '.998',
        '--hud-exit-x': '0px', '--hud-exit-y': '3px', '--hud-exit-scale': '.999', '--hud-control-y': '2px', '--hud-context-scale': '1.008',
      }) }),
      off: Object.freeze({ label: 'Без анимации', tokens: Object.freeze({
        '--b8-motion-press': '0ms', '--b8-motion-hover': '0ms', '--b8-motion-panel': '0ms', '--b8-motion-stagger': '0ms',
        '--hud-motion-ease': 'linear', '--hud-enter-x': '0px', '--hud-enter-y': '0px', '--hud-enter-scale': '1',
        '--hud-exit-x': '0px', '--hud-exit-y': '0px', '--hud-exit-scale': '1', '--hud-control-y': '0px', '--hud-context-scale': '1',
      }) }),
    }),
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

import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const races = ['human', 'ksi', 'reglane', 'morn', 'tikhie', 'kovanye'] as const

type BartenderAppearance = {
  variant: 'male' | 'female'
  pose: 'standing' | 'seated'
  mirrored: boolean
  sprite: string
  name: string
}

async function readPacks(page: import('@playwright/test').Page) {
  return page.evaluate((raceIds) => Object.fromEntries(raceIds.map(raceId => [
    raceId,
    (window as unknown as { b8BartenderPack: (race: string) => Record<string, { standingSprite: string; seatedSprite: string }> }).b8BartenderPack(raceId),
  ])), races)
}

test('all six races expose four full-size transparent bartender sprites', async ({ page }) => {
  await page.goto(prototype)
  const packs = await readPacks(page)
  const sprites = races.flatMap(race => {
    const pack = packs[race]
    expect(Object.keys(pack).sort()).toEqual(['female', 'male'])
    return Object.values(pack).flatMap(actor => [actor.standingSprite, actor.seatedSprite])
  })
  expect(new Set(sprites).size).toBe(24)

  for (const sprite of sprites) {
    const response = await page.request.get(`/prototypes/${sprite}`)
    expect(response.ok(), sprite).toBe(true)
    expect(response.headers()['content-type'], sprite).toContain('image/png')
  }

  const imageChecks = await page.evaluate(async (paths) => {
    const results: Array<{ path: string; width: number; height: number; transparent: boolean; opaque: boolean }> = []
    const canvas = document.createElement('canvas')
    canvas.width = 64
    canvas.height = 96
    const context = canvas.getContext('2d', { willReadFrequently: true })!
    for (const path of paths) {
      const image = new Image()
      image.src = `/prototypes/${path}`
      await image.decode()
      context.clearRect(0, 0, 64, 96)
      context.drawImage(image, 0, 0, 64, 96)
      const pixels = context.getImageData(0, 0, 64, 96).data
      let transparent = false
      let opaque = false
      for (let index = 3; index < pixels.length; index += 4) {
        if (pixels[index] === 0) transparent = true
        if (pixels[index] > 240) opaque = true
      }
      results.push({ path, width: image.naturalWidth, height: image.naturalHeight, transparent, opaque })
    }
    return results
  }, sprites)

  for (const check of imageChecks) {
    expect([check.width, check.height], check.path).toEqual([1024, 1536])
    expect(check.transparent, check.path).toBe(true)
    expect(check.opaque, check.path).toBe(true)
  }
})

test('npcSeed deterministically covers both actors, poses and mirrors for every race', async ({ page }) => {
  await page.goto(prototype)
  const results = await page.evaluate((raceIds) => raceIds.map(race => {
    const resolver = (window as unknown as {
      resolveBartenderAppearance: (raceId: string, seed: string) => BartenderAppearance
    }).resolveBartenderAppearance
    const combinations = new Map<string, BartenderAppearance>()
    for (let index = 0; index < 96 && combinations.size < 8; index += 1) {
      const appearance = resolver(race, `contract-${index}`)
      combinations.set(`${appearance.variant}/${appearance.pose}/${appearance.mirrored}`, appearance)
    }
    return {
      race,
      combinations: [...combinations.values()],
      repeated: resolver(race, 'stable-seed'),
      repeatedAgain: resolver(race, 'stable-seed'),
    }
  }), races)

  for (const result of results) {
    expect(result.combinations, result.race).toHaveLength(8)
    expect(result.repeatedAgain, result.race).toEqual(result.repeated)
  }
})

test('B8 renders every race pack without changing appearance during dialogue', async ({ page }) => {
  for (const race of races) {
    await page.goto(`${prototype}?layout=8V&race=${race}&npcSeed=stable-seed&update=race-bartenders`)
    const expected = await page.evaluate((raceId) => (window as unknown as {
      resolveBartenderAppearance: (race: string, seed: string) => BartenderAppearance
    }).resolveBartenderAppearance(raceId, 'stable-seed'), race)
    await page.locator('[data-building="bar"]').click()
    const sprite = page.locator('.social-npc-sprite[data-npc-id="barkeeper"]')
    await expect(sprite).toHaveAttribute('src', expected.sprite)
    await expect(sprite).toHaveAttribute('data-pose', expected.pose)
    await expect(sprite).toHaveAttribute('data-npc-variant', expected.variant)
    await expect(sprite).toHaveAttribute('data-mirrored', String(expected.mirrored))
    await expect(sprite).toHaveCSS('transform', expected.mirrored ? 'matrix(-1, 0, 0, 1, 0, 0)' : 'none')
    await expect(page.locator('.social-speaker')).toHaveText(expected.name)
    if (race === 'reglane') {
      await expect(page.locator('.social-npc-sprite[data-npc-id="dors"]')).not.toHaveAttribute('src', expected.sprite)
    }
    await page.locator('[data-social-action="greeting"]').click()
    await expect(page.locator('.social-quote')).toContainText('Ну, заходи ещё')
    await expect(page.locator('.social-quote')).not.toContainText('Всегда рад.')
    await expect(sprite).toHaveAttribute('src', expected.sprite)
    await expect(sprite).toHaveAttribute('data-pose', expected.pose)
    await expect(sprite).toHaveAttribute('data-mirrored', String(expected.mirrored))
    await page.screenshot({ path: `test-results/visual/b8-bartender-${race}-1440.png`, fullPage: true, animations: 'disabled' })

    await page.goto(`${prototype}?layout=8V&race=${race}&update=race-bartenders`)
    const standing = await page.evaluate((raceId) => (window as unknown as {
      resolveBartenderAppearance: (race: string, seed: string) => BartenderAppearance
    }).resolveBartenderAppearance(raceId, ''), race)
    await page.locator('[data-building="bar"]').click()
    const defaultSprite = page.locator('.social-npc-sprite[data-npc-id="barkeeper"]')
    await expect(defaultSprite).toHaveAttribute('src', standing.sprite)
    await expect(defaultSprite).toHaveAttribute('data-pose', 'standing')
    await expect(defaultSprite).toHaveAttribute('data-npc-variant', 'male')
    await expect(defaultSprite).toHaveAttribute('data-mirrored', 'false')
    await page.screenshot({
      path: `test-results/visual/b8-bartender-${race}-standing-1440.png`,
      fullPage: true,
      animations: 'disabled',
    })
  }
})

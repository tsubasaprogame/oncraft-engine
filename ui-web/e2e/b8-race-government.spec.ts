import { expect, test } from '@playwright/test'

const prototype = '/prototypes/city-command-center-v8.html'
const races = ['human', 'ksi', 'reglane', 'morn', 'tikhie', 'kovanye'] as const

type Actor = {
  id: string
  name: string
  standingSprite: string
  seatedSprite: string
}

async function readGovernmentPacks(page: import('@playwright/test').Page) {
  return page.evaluate((raceIds) => Object.fromEntries(raceIds.map(raceId => [
    raceId,
    (window as unknown as { b8GovernmentPack: (race: string) => Actor[] }).b8GovernmentPack(raceId),
  ])), races)
}

test('government packs are complete and share no sprite with bartender packs', async ({ page }) => {
  await page.goto(prototype)
  const packs = await readGovernmentPacks(page)
  const bartenderSprites = await page.evaluate((raceIds) => raceIds.flatMap(raceId => {
    const pack = (window as unknown as {
      b8BartenderPack: (race: string) => Record<string, { standingSprite: string; seatedSprite: string }>
    }).b8BartenderPack(raceId)
    return Object.values(pack).flatMap(actor => [actor.standingSprite, actor.seatedSprite])
  }), races)
  const governmentSprites = races.flatMap(race => {
    const actors = packs[race]
    expect(actors).toHaveLength(2)
    expect(new Set(actors.map(actor => actor.id)).size).toBe(2)
    return actors.flatMap(actor => [actor.standingSprite, actor.seatedSprite])
  })
  expect(new Set(governmentSprites).size).toBe(24)
  expect(governmentSprites.filter(sprite => bartenderSprites.includes(sprite))).toEqual([])
  expect(governmentSprites.filter(sprite => /bartender|barkeeper|dors/i.test(sprite))).toEqual([])
  expect(packs.reglane.flatMap(actor => [actor.standingSprite, actor.seatedSprite]))
    .toEqual([
      'assets/procedural/npc/government/reglane/actor-a.png',
      'assets/procedural/npc/government/reglane/actor-a-seated.png',
      'assets/procedural/npc/government/reglane/actor-b.png',
      'assets/procedural/npc/government/reglane/actor-b-seated.png',
    ])
})

test('all races use separate matching places and remain fixed during dialogue', async ({ page }) => {
  for (const race of races) {
    await page.addInitScript(() => { Math.random = () => 0 })
    await page.goto(`${prototype}?layout=8V&race=${race}&npcSeed=first-seed`)
    await page.locator('[data-building="archive"]').click()
    const sprites = page.locator('.social-npc-sprite')
    await expect(sprites).toHaveCount(2)
    await expect(sprites.nth(0)).toHaveAttribute('data-placement', 'standing-left')
    await expect(sprites.nth(0)).toHaveAttribute('data-pose', 'standing')
    await expect(sprites.nth(0)).toHaveAttribute('src', /(?<!-seated)\.png$/)
    await expect(sprites.nth(1)).toHaveAttribute('data-placement', 'seated-left')
    await expect(sprites.nth(1)).toHaveAttribute('data-pose', 'seated')
    await expect(sprites.nth(1)).toHaveAttribute('src', /-seated\.png$/)
    const before = await sprites.evaluateAll(elements => elements.map(element => ({
      id: element.getAttribute('data-npc-id'),
      src: element.getAttribute('src'),
      place: element.getAttribute('data-placement'),
      mirror: element.getAttribute('data-mirrored'),
    })))
    await page.locator('.social-hotspot').nth(1).click()
    await page.locator('[data-social-action]').first().click()
    expect(await sprites.evaluateAll(elements => elements.map(element => ({
      id: element.getAttribute('data-npc-id'),
      src: element.getAttribute('src'),
      place: element.getAttribute('data-placement'),
      mirror: element.getAttribute('data-mirrored'),
    })))).toEqual(before)
    await page.screenshot({ path: `test-results/visual/b8-government-${race}-1440.png`, fullPage: true, animations: 'disabled' })
  }
})

test('government mirrors both poses and a missing sprite does not block dialogue', async ({ page }) => {
  await page.addInitScript(() => { Math.random = () => 0.999999 })
  await page.route('**/assets/procedural/npc/government/reglane/actor-b.png', route => route.abort())
  await page.goto(`${prototype}?layout=8V&race=reglane&npcSeed=another-seed`)
  await page.locator('[data-building="archive"]').click()
  const sprites = page.locator('.social-npc-sprite')
  await expect(sprites.nth(0)).toHaveAttribute('data-placement', 'seated-right')
  await expect(sprites.nth(0)).toHaveAttribute('data-pose', 'seated')
  await expect(sprites.nth(0)).toHaveAttribute('data-mirrored', 'true')
  await expect(sprites.nth(1)).toHaveAttribute('data-placement', 'standing-right')
  await expect(sprites.nth(1)).toHaveAttribute('data-pose', 'standing')
  await expect(sprites.nth(1)).toHaveAttribute('data-mirrored', 'true')
  await expect(sprites.nth(1)).toBeHidden()
  await page.locator('.social-hotspot').nth(1).click()
  await expect(page.locator('.social-speaker')).toHaveText('Кел-Ор')
  await page.locator('[data-social-action]').first().click()
  await expect(page.locator('.social-quote')).toContainText('документ')
})

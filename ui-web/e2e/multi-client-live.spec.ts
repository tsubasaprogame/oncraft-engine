import { expect, test } from '@playwright/test'
import { spawn, type ChildProcess } from 'node:child_process'
import { mkdir, readFile, rm, writeFile } from 'node:fs/promises'
import { createServer } from 'node:net'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const uiRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..')
const projectRoot = path.resolve(uiRoot, '..')
let bridge: ChildProcess | undefined
let proxy: ChildProcess | undefined
let webPort = 0
let bridgeLog = ''
let proxyLog = ''

async function freePort(): Promise<number> {
  const server = createServer()
  await new Promise<void>((resolve, reject) => server.listen(0, '127.0.0.1', resolve).once('error', reject))
  const address = server.address()
  if (!address || typeof address === 'string') throw new Error('No free TCP port')
  const port = address.port
  await new Promise<void>((resolve) => server.close(() => resolve()))
  return port
}

async function waitFor(check: () => Promise<boolean>, description: string, timeoutMs = 90_000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (await check()) return
    if (bridge?.exitCode != null) throw new Error(`Bridge exited:\n${bridgeLog}`)
    if (proxy?.exitCode != null) throw new Error(`Web proxy exited:\n${proxyLog}`)
    await new Promise((resolve) => setTimeout(resolve, 250))
  }
  throw new Error(`Timed out: ${description}\nBridge:\n${bridgeLog}\nProxy:\n${proxyLog}`)
}

async function stopOwned(child: ChildProcess | undefined) {
  if (!child?.pid || child.exitCode != null || child.signalCode != null) return
  if (process.platform === 'win32') {
    await new Promise<void>((resolve) => {
      const killer = spawn('taskkill.exe', ['/PID', String(child.pid), '/T', '/F'], { stdio: 'ignore' })
      killer.once('exit', () => resolve())
      killer.once('error', () => resolve())
    })
  } else {
    child.kill('SIGTERM')
  }
}

test.beforeAll(async () => {
  const renderPort = await freePort()
  webPort = await freePort()
  const saveDir = path.join(uiRoot, 'test-results', 'multi-client-save')
  await rm(saveDir, { recursive: true, force: true })
  await mkdir(saveDir, { recursive: true })
  const player = JSON.parse(await readFile(path.join(projectRoot, 'saves', 'player.json'), 'utf8'))
  player.inventory.slots['multi-client-iron'] = {
    instanceId: 'multi-client-iron',
    templateId: 'iron',
    customName: null,
    count: 5,
    customStats: {},
    durability: null,
    type: 'ITEM',
  }
  await writeFile(path.join(saveDir, 'player.json'), JSON.stringify(player, null, 2))

  const isWindows = process.platform === 'win32'
  const gradleArguments = [
    '--no-daemon', ':render-bridge:run', '--console=plain',
    `-Doncraft.render.port=${renderPort}`,
    `-Doncraft.saves.dir=${saveDir}`,
  ]
  bridge = spawn(
    isWindows ? (process.env.ComSpec ?? 'cmd.exe') : path.join(projectRoot, 'gradlew'),
    isWindows
      ? ['/d', '/s', '/c', path.join(projectRoot, 'gradlew.bat'), ...gradleArguments]
      : gradleArguments,
    {
      cwd: projectRoot,
      env: { ...process.env, JAVA_HOME: process.env.JAVA_HOME ?? 'C:\\Users\\User\\.jdks\\ms-21.0.12.1' },
      stdio: ['ignore', 'pipe', 'pipe'],
    },
  )
  bridge.stdout?.on('data', (chunk) => { bridgeLog += String(chunk) })
  bridge.stderr?.on('data', (chunk) => { bridgeLog += String(chunk) })
  await waitFor(async () => bridgeLog.includes('loopback port='), 'real render bridge startup')

  proxy = spawn(process.execPath, ['server/runtime-server.mjs'], {
    cwd: uiRoot,
    env: { ...process.env, ONCRAFT_RENDER_PORT: String(renderPort), ONCRAFT_WEB_PORT: String(webPort) },
    stdio: ['ignore', 'pipe', 'pipe'],
  })
  proxy.stdout?.on('data', (chunk) => { proxyLog += String(chunk) })
  proxy.stderr?.on('data', (chunk) => { proxyLog += String(chunk) })
  await waitFor(async () => {
    try {
      return (await fetch(`http://127.0.0.1:${webPort}/healthz`)).ok
    } catch {
      return false
    }
  }, 'real web proxy startup', 15_000)
})

test.afterAll(async () => {
  await stopOwned(proxy)
  await stopOwned(bridge)
})

test('two real browser clients have independent profiles and exchange items', async ({ browser }) => {
  test.setTimeout(120_000)
  const firstContext = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  const secondContext = await browser.newContext({ viewport: { width: 1440, height: 900 } })
  try {
    const first = await firstContext.newPage()
    await first.goto(`http://127.0.0.1:${webPort}/?runtime=live`)
    await expect(first.getByTestId('game-shell')).toHaveAttribute('data-runtime-status', 'connected')
    await first.getByRole('button', { name: /^Инвентарь/ }).click()
    const rootInventory = first.getByTestId('inventory-panel')
    await expect(rootInventory.getByTestId('trade-local-player')).toHaveText('Ranger · local_player')

    const second = await secondContext.newPage()
    await second.goto(`http://127.0.0.1:${webPort}/?runtime=live`)
    await expect(second.getByTestId('game-shell')).toHaveAttribute('data-runtime-status', 'connected')
    await second.getByRole('button', { name: /^Инвентарь/ }).click()
    const secondaryInventory = second.getByTestId('inventory-panel')
    await expect(rootInventory.getByTestId('trade-local-player')).toHaveText('Ranger · local_player')
    await expect(secondaryInventory.getByTestId('trade-local-player')).toHaveText('Пилот 2 · player-2')
    await expect(rootInventory.getByLabel('Получатель', { exact: true })).toHaveValue('player-2')
    await expect(secondaryInventory.getByLabel('Получатель', { exact: true })).toHaveValue('local_player')
    await expect(secondaryInventory.getByLabel('Предмет для передачи', { exact: true })).toBeDisabled()

    await rootInventory.getByLabel('Предмет для передачи', { exact: true }).selectOption('iron')
    await rootInventory.getByLabel('Количество для передачи', { exact: true }).fill('2')
    await rootInventory.getByRole('button', { name: 'Передать предметы' }).click()

    await expect(rootInventory.locator('.inventory-slot').filter({ hasText: 'Iron' }).locator('b')).toHaveText('3')
    await expect(secondaryInventory.locator('.inventory-slot').filter({ hasText: 'Iron' }).locator('b')).toHaveText('2')
    await expect(rootInventory.locator('.item-transfer-submit')).toHaveCSS('border-radius', '2px')
    await first.screenshot({ path: 'test-results/visual/multi-client-root.png', fullPage: true, animations: 'disabled' })
    await second.screenshot({ path: 'test-results/visual/multi-client-secondary.png', fullPage: true, animations: 'disabled' })

    await second.close()
    await expect(rootInventory.getByText('Нет подключённых игроков для обмена.')).toBeVisible()
    await expect(rootInventory.getByLabel('Получатель', { exact: true })).toBeDisabled()
  } finally {
    await firstContext.close()
    await secondContext.close()
  }
})

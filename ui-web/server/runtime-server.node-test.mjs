import assert from 'node:assert/strict'
import { once } from 'node:events'
import { mkdtemp, rm, writeFile } from 'node:fs/promises'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import path from 'node:path'
import test from 'node:test'
import WebSocket from 'ws'
import { createRuntimeServer } from './runtime-server.mjs'

const listen = (server) => new Promise((resolve) => server.listen(0, '127.0.0.1', resolve))
const closeServer = (server) => new Promise((resolve) => server.close(resolve))

async function waitFor(predicate, description) {
  const deadline = Date.now() + 3000
  while (Date.now() < deadline) {
    const value = predicate()
    if (value) return value
    await new Promise((resolve) => setTimeout(resolve, 10))
  }
  assert.fail(`Timed out waiting for ${description}`)
}

function messagesFor(socket) {
  const messages = []
  socket.on('message', (payload) => messages.push(JSON.parse(payload.toString('utf8'))))
  return messages
}

test('serves the HUD and relays snapshots and commands without confusing clients', async (t) => {
  const staticRoot = await mkdtemp(path.join(tmpdir(), 'oncraft-web-'))
  await writeFile(path.join(staticRoot, 'index.html'), '<!doctype html><title>OnCraft test</title>')

  const bridgeSockets = new Set()
  const receivedCommands = []
  const bridge = createServer((socket) => {
    bridgeSockets.add(socket)
    socket.on('close', () => bridgeSockets.delete(socket))
    let buffer = ''
    socket.on('data', (chunk) => {
      buffer += chunk.toString('utf8')
      let newline = buffer.indexOf('\n')
      while (newline >= 0) {
        receivedCommands.push(JSON.parse(buffer.slice(0, newline)))
        buffer = buffer.slice(newline + 1)
        newline = buffer.indexOf('\n')
      }
    })
    socket.write(`${JSON.stringify({
      schemaVersion: 1, type: 'SNAPSHOT', sequence: 1, tick: 5, systemId: 'sol', ships: [], bodies: [],
      location: { kind: 'SPACE', landableTargetIds: [] },
    })}\n`)
  })
  await listen(bridge)

  const runtime = createRuntimeServer({
    webPort: 0,
    renderPort: bridge.address().port,
    staticRoot,
    logger: { error: () => {} },
  })
  const address = await runtime.listen()
  const baseUrl = `http://127.0.0.1:${address.port}`
  const clients = []

  t.after(async () => {
    for (const client of clients) client.terminate()
    await runtime.close()
    for (const socket of bridgeSockets) socket.destroy()
    await closeServer(bridge)
    await rm(staticRoot, { recursive: true, force: true })
  })

  const page = await fetch(`${baseUrl}/`)
  assert.equal(page.status, 200)
  assert.match(await page.text(), /OnCraft test/)
  assert.deepEqual(await (await fetch(`${baseUrl}/healthz`)).json(), { ok: true, renderConnected: false })

  const first = new WebSocket(`ws://127.0.0.1:${address.port}/ws`)
  const second = new WebSocket(`ws://127.0.0.1:${address.port}/ws`)
  clients.push(first, second)
  const firstMessages = messagesFor(first)
  const secondMessages = messagesFor(second)
  await Promise.all([once(first, 'open'), once(second, 'open')])
  await waitFor(() => firstMessages.some((message) => message.channel === 'status' && message.status === 'connected'), 'first connection')
  await waitFor(() => secondMessages.some((message) => message.channel === 'status' && message.status === 'connected'), 'second connection')
  await waitFor(() => secondMessages.some((message) => message.channel === 'render' && message.message.type === 'SNAPSHOT'), 'snapshot forwarding')
  assert.equal((await (await fetch(`${baseUrl}/healthz`)).json()).renderConnected, true)

  const firstClosed = once(first, 'close')
  first.close()
  await firstClosed
  assert.equal((await (await fetch(`${baseUrl}/healthz`)).json()).renderConnected, true)

  const command = { schemaVersion: 1, type: 'COMMAND', commandId: 'web-test-1', kind: 'START_TURN' }
  second.send(JSON.stringify(command))
  await waitFor(() => receivedCommands.some((candidate) => candidate.commandId === command.commandId), 'command forwarding')

  second.send(JSON.stringify({ type: 'NOT_A_COMMAND' }))
  await waitFor(() => secondMessages.some((message) => message.channel === 'status' && message.status === 'error'), 'invalid envelope response')
  assert.equal(receivedCommands.length, 1)
})

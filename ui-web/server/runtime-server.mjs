import { createReadStream } from 'node:fs'
import { stat } from 'node:fs/promises'
import { createServer } from 'node:http'
import { Socket } from 'node:net'
import path from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { WebSocketServer, WebSocket } from 'ws'

const moduleDirectory = path.dirname(fileURLToPath(import.meta.url))
const defaultRoot = path.resolve(moduleDirectory, '..', 'dist')
const loopback = '127.0.0.1'
// One render snapshot cannot exceed 8 MiB on either hop. The same bound is
// used for TCP line buffering and the WebSocket payload limit; a larger
// message is a protocol failure, not a reason to grow memory silently.
export const maxRenderMessageBytes = 8 * 1024 * 1024
const contentTypes = new Map([
  ['.css', 'text/css; charset=utf-8'],
  ['.html', 'text/html; charset=utf-8'],
  ['.js', 'text/javascript; charset=utf-8'],
  ['.json', 'application/json; charset=utf-8'],
  ['.png', 'image/png'],
  ['.jpg', 'image/jpeg'],
  ['.jpeg', 'image/jpeg'],
  ['.svg', 'image/svg+xml'],
  ['.webp', 'image/webp'],
  ['.woff2', 'font/woff2'],
])

const sendJson = (response, status, body) => {
  const payload = JSON.stringify(body)
  response.writeHead(status, { 'content-type': 'application/json; charset=utf-8', 'content-length': Buffer.byteLength(payload) })
  response.end(payload)
}

const sendSocketJson = (socket, body) => {
  if (socket.readyState === WebSocket.OPEN) socket.send(JSON.stringify(body))
}

export function createRuntimeServer({
  webPort = Number(process.env.ONCRAFT_WEB_PORT ?? 4780),
  renderPort = Number(process.env.ONCRAFT_RENDER_PORT ?? 4747),
  staticRoot = defaultRoot,
  logger = console,
  maxMessageBytes = maxRenderMessageBytes,
} = {}) {
  const renderSockets = new Set()
  const server = createServer(async (request, response) => {
    if (request.url === '/healthz') {
      sendJson(response, 200, { ok: true, renderConnected: renderSockets.size > 0 })
      return
    }
    if (request.method !== 'GET' && request.method !== 'HEAD') {
      sendJson(response, 405, { error: 'Method not allowed' })
      return
    }
    try {
      const requestPath = decodeURIComponent(new URL(request.url ?? '/', 'http://localhost').pathname)
      const relativePath = requestPath === '/' ? 'index.html' : requestPath.replace(/^\/+/, '')
      const filePath = path.resolve(staticRoot, relativePath)
      if (filePath !== staticRoot && !filePath.startsWith(`${staticRoot}${path.sep}`)) {
        sendJson(response, 403, { error: 'Forbidden' })
        return
      }
      const fileStat = await stat(filePath)
      if (!fileStat.isFile()) throw new Error('Not a file')
      response.writeHead(200, {
        'content-type': contentTypes.get(path.extname(filePath)) ?? 'application/octet-stream',
        'content-length': fileStat.size,
        'cache-control': 'no-cache',
      })
      if (request.method === 'HEAD') response.end()
      else createReadStream(filePath).pipe(response)
    } catch {
      sendJson(response, 404, { error: 'Build the UI with npm run build first' })
    }
  })

  const webSockets = new WebSocketServer({ noServer: true, maxPayload: maxMessageBytes })
  server.on('upgrade', (request, socket, head) => {
    if (request.url !== '/ws') {
      socket.destroy()
      return
    }
    webSockets.handleUpgrade(request, socket, head, (webSocket) => webSockets.emit('connection', webSocket, request))
  })

  webSockets.on('connection', (webSocket) => {
    const renderSocket = new Socket()
    // Buffers, not strings: a multibyte UTF-8 character can be split between
    // two TCP chunks, and chunk.toString('utf8') would corrupt it.
    let bufferedChunks = []
    let bufferedBytes = 0
    let socketConnected = false
    const closeBoth = () => {
      renderSocket.destroy()
      if (webSocket.readyState === WebSocket.OPEN) webSocket.close()
    }

    sendSocketJson(webSocket, { channel: 'status', status: 'connecting' })
    renderSocket.connect(renderPort, loopback, () => {
      socketConnected = true
      renderSockets.add(renderSocket)
      sendSocketJson(webSocket, { channel: 'status', status: 'connected' })
    })
    renderSocket.setNoDelay(true)
    renderSocket.on('data', (chunk) => {
      bufferedChunks.push(chunk)
      bufferedBytes += chunk.length
      if (bufferedBytes > maxMessageBytes + 1) {
        // +1 allows the newline terminator of a message exactly at the limit.
        logger.error(`Render message buffer exceeded ${maxMessageBytes} bytes`)
        closeBoth()
        return
      }
      let buffer = bufferedChunks.length === 1 ? bufferedChunks[0] : Buffer.concat(bufferedChunks)
      let newline = buffer.indexOf(0x0a)
      while (newline >= 0) {
        const line = buffer.subarray(0, newline).toString('utf8').trim()
        buffer = buffer.subarray(newline + 1)
        bufferedBytes = buffer.length
        if (line) {
          try {
            sendSocketJson(webSocket, { channel: 'render', message: JSON.parse(line) })
          } catch {
            logger.error('Render bridge sent invalid JSON')
          }
        }
        newline = buffer.indexOf(0x0a)
      }
      bufferedChunks = buffer.length > 0 ? [buffer] : []
    })
    renderSocket.on('close', () => {
      socketConnected = false
      renderSockets.delete(renderSocket)
      sendSocketJson(webSocket, { channel: 'status', status: 'disconnected', message: 'Соединение с игровым мостом закрыто' })
    })
    renderSocket.on('error', (error) => {
      socketConnected = false
      logger.error(`Render bridge connection failed: ${error.message}`)
    })
    webSocket.on('message', (payload) => {
      if (!socketConnected || renderSocket.destroyed) {
        sendSocketJson(webSocket, { channel: 'status', status: 'disconnected', message: 'Команда не отправлена: игровой мост недоступен' })
        return
      }
      try {
        const command = JSON.parse(payload.toString('utf8'))
        if (command?.schemaVersion !== 1 || command?.type !== 'COMMAND' || typeof command?.commandId !== 'string' || typeof command?.kind !== 'string') {
          throw new Error('Invalid render command envelope')
        }
        renderSocket.write(`${JSON.stringify(command)}\n`)
      } catch (error) {
        sendSocketJson(webSocket, { channel: 'status', status: 'error', message: `Некорректная команда: ${error.message}` })
      }
    })
    webSocket.on('close', () => renderSocket.destroy())
    webSocket.on('error', () => renderSocket.destroy())
  })

  let closePromise
  const close = () => {
    if (closePromise) return closePromise
    closePromise = new Promise((resolve) => {
      for (const client of webSockets.clients) client.terminate()
      for (const renderSocket of renderSockets) renderSocket.destroy()
      renderSockets.clear()
      webSockets.close()
      if (server.listening) server.close(() => resolve())
      else resolve()
    })
    return closePromise
  }

  return {
    listen: () => new Promise((resolve) => server.listen(webPort, loopback, () => resolve(server.address()))),
    close,
    server,
  }
}

const isEntryPoint = process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href
if (isEntryPoint) {
  const runtime = createRuntimeServer()
  const port = await runtime.listen()
  console.log(`OnCraft web HUD: http://${loopback}:${port.port} (render bridge ${loopback}:${process.env.ONCRAFT_RENDER_PORT ?? 4747})`)
  const shutdown = async () => {
    await runtime.close()
    process.exit(0)
  }
  process.on('SIGINT', shutdown)
  process.on('SIGTERM', shutdown)
}

import path from "path"
import react from "@vitejs/plugin-react"
import { defineConfig, type Plugin } from "vite"
import { inspectAttr } from 'kimi-plugin-inspect-react'

const b8DefaultDevelopmentHud = (): Plugin => ({
  name: 'b8-default-development-hud',
  configureServer(server) {
    server.middlewares.use((request, response, next) => {
      if (!['GET', 'HEAD'].includes(request.method ?? '')) {
        next()
        return
      }
      const url = new URL(request.url ?? '/', 'http://localhost')
      if (
        url.pathname !== '/'
        || url.searchParams.get('runtime') === 'live'
        || url.searchParams.get('hud') === 'react'
      ) {
        next()
        return
      }
      response.statusCode = 302
      response.setHeader('Location', `/prototypes/city-command-center-v8.html${url.search}`)
      response.end()
    })
  },
})

// https://vite.dev/config/
export default defineConfig({
  base: './',
  plugins: [b8DefaultDevelopmentHud(), inspectAttr(), react()],
  server: {
    port: 3000,
  },
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "./src"),
    },
  },
});

import { defineConfig } from '@playwright/test'

// The desktop host exports both variables; Node warns and ignores NO_COLOR.
// Keep the explicit FORCE_COLOR choice for both the runner and Vite child.
delete process.env.NO_COLOR

export default defineConfig({
  testDir: './e2e',
  outputDir: './test-results',
  fullyParallel: false,
  workers: 1,
  reporter: 'list',
  use: {
    baseURL: 'http://127.0.0.1:4173',
    viewport: { width: 1440, height: 900 },
    screenshot: 'only-on-failure',
  },
  webServer: {
    command: 'npm run dev -- --host 127.0.0.1 --port 4173',
    url: 'http://127.0.0.1:4173',
    reuseExistingServer: false,
    timeout: 120_000,
  },
})

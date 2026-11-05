import { StrictMode } from 'react'
import { createRoot } from 'react-dom/client'
import { BrowserRouter } from 'react-router'
import './index.css'
import App from './App.tsx'
import { InterfaceProvider } from './ui/InterfaceContext'

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <BrowserRouter>
      <InterfaceProvider>
        <App />
      </InterfaceProvider>
    </BrowserRouter>
  </StrictMode>,
)

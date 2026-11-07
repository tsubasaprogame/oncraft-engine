import { useEffect, useId, useLayoutEffect, useRef } from 'react'
import type { ReactNode } from 'react'
import { X } from 'lucide-react'

interface OverlayProps {
  title: string
  onClose: () => void
  children: ReactNode
  editing?: boolean
  externalCommands?: boolean
}

const focusableSelector = 'a[href], button:not([disabled]), input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'

export function Overlay({ title, onClose, children, editing = false, externalCommands = false }: OverlayProps) {
  const titleId = useId()
  const dialogRef = useRef<HTMLElement>(null)
  const closeRef = useRef<HTMLButtonElement>(null)
  const onCloseRef = useRef(onClose)
  const editingRef = useRef(editing)

  useEffect(() => {
    onCloseRef.current = onClose
    editingRef.current = editing
  }, [editing, onClose])

  useLayoutEffect(() => {
    const previouslyFocused = document.activeElement instanceof HTMLElement ? document.activeElement : null
    const focusInitial = () => {
      const registeredClose = externalCommands
        ? dialogRef.current?.querySelector<HTMLElement>('[data-command-id="overlay.close"]')
        : null
      const initialFocus = closeRef.current ?? registeredClose ?? dialogRef.current?.querySelector<HTMLElement>(focusableSelector)
      initialFocus?.focus()
    }
    focusInitial()
    const focusTimer = window.setTimeout(focusInitial, 0)

    const onKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        event.preventDefault()
        if (!editingRef.current) onCloseRef.current()
        return
      }
      if (event.key !== 'Tab' || editingRef.current) return

      const dialog = dialogRef.current
      if (!dialog) return
      const focusable = Array.from(dialog.querySelectorAll<HTMLElement>(focusableSelector))
      if (!focusable.length) {
        event.preventDefault()
        return
      }

      const first = focusable[0]
      const last = focusable[focusable.length - 1]
      const active = document.activeElement
      if (event.shiftKey && (active === first || !dialog.contains(active))) {
        event.preventDefault()
        last.focus()
      } else if (!event.shiftKey && (active === last || !dialog.contains(active))) {
        event.preventDefault()
        first.focus()
      }
    }

    window.addEventListener('keydown', onKeyDown)
    return () => {
      window.clearTimeout(focusTimer)
      window.removeEventListener('keydown', onKeyDown)
      previouslyFocused?.focus()
    }
  }, [externalCommands])

  return (
    <div
      className="overlay-backdrop"
      onMouseDown={(event) => {
        if (!editing && event.target === event.currentTarget) onClose()
      }}
    >
      <section ref={dialogRef} className="overlay-window" role="dialog" aria-modal={editing ? undefined : true} aria-labelledby={titleId}>
        <header className="overlay-header">
          <div>
            <span className="eyebrow">ONCRAFT / ТАКТИЧЕСКИЙ ИНТЕРФЕЙС</span>
            <h2 id={titleId}>{title}</h2>
          </div>
          {!externalCommands && <button ref={closeRef} type="button" className="icon-button overlay-close" onClick={() => { if (!editing) onClose() }} aria-label="Закрыть панель">
            <X size={21} />
          </button>}
        </header>
        <div className="overlay-content">{children}</div>
      </section>
    </div>
  )
}

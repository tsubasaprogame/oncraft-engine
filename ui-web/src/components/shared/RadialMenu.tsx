import { useEffect, useRef } from 'react'
import type { Dispatch } from '../../types'

export function RadialMenu({ dispatch, onClose }: { dispatch: Dispatch; onClose: () => void }) {
  const continueRef = useRef<HTMLButtonElement>(null)
  useEffect(() => { continueRef.current?.focus() }, [])
  return (
    <div className="radial-menu" role="dialog" aria-modal="true" aria-label="Меню игры">
      <div className="radial-shell">
        <div className="radial-core">OC</div>
        <button ref={continueRef} type="button" className="radial-action radial-continue" onClick={onClose}>Продолжить<small>Esc</small></button>
        <button type="button" className="radial-action radial-settings" onClick={() => { onClose(); dispatch({ type: 'overlay/open', overlay: 'settings' }) }}>Настройки<small>интерфейс · яркость</small></button>
        <button type="button" className="radial-action radial-save" disabled title="Сохранение недоступно: игровой save API не подключён">Сохранить игру<small>save API не подключён</small></button>
        <button type="button" className="radial-action radial-load" disabled title="Загрузка недоступна: игровой save API не подключён">Загрузить игру<small>save API не подключён</small></button>
        <button type="button" className="radial-action radial-exit" disabled title="Выход недоступен: главное меню не подключено">Выйти в главное меню<small>главное меню не подключено</small></button>
      </div>
      <span className="radial-caption">МЕНЮ ИГРЫ · ESC — ЗАКРЫТЬ</span>
    </div>
  )
}

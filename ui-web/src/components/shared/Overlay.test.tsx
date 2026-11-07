import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import { Overlay } from './Overlay'

afterEach(cleanup)

it('provides an accessible dialog, initial focus, Escape close, and focus return', async () => {
  const user = userEvent.setup()
  const onClose = vi.fn()
  const trigger = document.createElement('button')
  trigger.textContent = 'Открыть'
  document.body.appendChild(trigger)
  trigger.focus()

  const { rerender } = render(
    <Overlay title="Тестовая панель" onClose={onClose}>
      <p>Содержимое</p>
    </Overlay>,
  )

  const dialog = screen.getByRole('dialog', { name: 'Тестовая панель' })
  expect(dialog).toHaveAttribute('aria-modal', 'true')
  expect(screen.getByRole('button', { name: 'Закрыть панель' })).toHaveFocus()

  await user.keyboard('{Escape}')
  expect(onClose).toHaveBeenCalledTimes(1)

  rerender(<></>)
  expect(trigger).toHaveFocus()
  trigger.remove()
})

it('closes from the backdrop without activating dialog content', async () => {
  const user = userEvent.setup()
  const onClose = vi.fn()
  const onAction = vi.fn()
  const { container } = render(
    <Overlay title="Подтверждение" onClose={onClose}>
      <button type="button" onClick={onAction}>Опасное действие</button>
    </Overlay>,
  )

  await user.click(container.querySelector('.overlay-backdrop')!)
  expect(onClose).toHaveBeenCalledTimes(1)
  expect(onAction).not.toHaveBeenCalled()
})

it('cycles Tab from the last dialog control back to the close button', async () => {
  const user = userEvent.setup()
  render(
    <>
      <button type="button">Фон</button>
      <Overlay title="Цикл Tab" onClose={vi.fn()}>
        <button type="button">Первый</button>
        <button type="button">Последний</button>
      </Overlay>
    </>,
  )

  const close = screen.getByRole('button', { name: 'Закрыть панель' })
  const first = screen.getByRole('button', { name: 'Первый' })
  const last = screen.getByRole('button', { name: 'Последний' })
  expect(close).toHaveFocus()
  await user.tab()
  expect(first).toHaveFocus()
  await user.tab()
  expect(last).toHaveFocus()
  await user.tab()
  expect(close).toHaveFocus()
  expect(screen.getByRole('button', { name: 'Фон' })).not.toHaveFocus()
})

it('keeps Escape and backdrop closing inactive while layout editing is scoped to the overlay', async () => {
  const user = userEvent.setup()
  const onClose = vi.fn()
  const { container } = render(
    <Overlay title="Редактирование" onClose={onClose} editing>
      <button type="button">Команда</button>
    </Overlay>,
  )

  await user.keyboard('{Escape}')
  await user.click(container.querySelector('.overlay-backdrop')!)
  expect(onClose).not.toHaveBeenCalled()
  expect(screen.getByRole('dialog', { name: 'Редактирование' })).toBeInTheDocument()
})

it('lets Tab reach the external layout editor and return while editing', async () => {
  const user = userEvent.setup()
  render(
    <>
      <button type="button">Внешний редактор</button>
      <Overlay title="Редактирование карты" onClose={vi.fn()} editing>
        <button type="button">Зарегистрированная команда</button>
      </Overlay>
      <button type="button">После панели</button>
    </>,
  )

  const dialog = screen.getByRole('dialog', { name: 'Редактирование карты' })
  expect(dialog).not.toHaveAttribute('aria-modal', 'true')
  expect(screen.getByRole('button', { name: 'Закрыть панель' })).toHaveFocus()
  await user.tab({ shift: true })
  expect(screen.getByRole('button', { name: 'Внешний редактор' })).toHaveFocus()
  await user.tab()
  expect(screen.getByRole('button', { name: 'Закрыть панель' })).toHaveFocus()
  await user.tab()
  expect(screen.getByRole('button', { name: 'Зарегистрированная команда' })).toHaveFocus()
  await user.tab()
  expect(screen.getByRole('button', { name: 'После панели' })).toHaveFocus()
})

it('cycles Shift+Tab from the close button to the last dialog control', async () => {
  const user = userEvent.setup()
  render(
    <>
      <button type="button">Фон</button>
      <Overlay title="Обратный цикл Tab" onClose={vi.fn()}>
        <button type="button">Первый</button>
        <button type="button">Последний</button>
      </Overlay>
    </>,
  )

  const close = screen.getByRole('button', { name: 'Закрыть панель' })
  const first = screen.getByRole('button', { name: 'Первый' })
  const last = screen.getByRole('button', { name: 'Последний' })
  expect(close).toHaveFocus()
  await user.tab({ shift: true })
  expect(last).toHaveFocus()
  await user.tab({ shift: true })
  expect(first).toHaveFocus()
  await user.tab({ shift: true })
  expect(close).toHaveFocus()
  expect(screen.getByRole('button', { name: 'Фон' })).not.toHaveFocus()
})

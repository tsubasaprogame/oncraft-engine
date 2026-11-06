import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it } from 'vitest'
import App from './App'

afterEach(cleanup)

it('buys, manually installs, and uses scanner-mk2 after takeoff', async () => {
  const user = userEvent.setup()
  render(<App />)
  await user.click(screen.getByRole('button', { name: 'Маршрут' }))
  await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
  await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
  await user.click(screen.getByRole('button', { name: 'Сесть' }))
  await user.click(screen.getByRole('tab', { name: 'Оборудование' }))
  await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
  await user.click(screen.getByRole('button', { name: 'Купить в трюм' }))
  await user.click(screen.getByRole('button', { name: 'Да' }))
  expect(screen.getByText('Сканер MK II перемещён в трюм')).toBeInTheDocument()
  expect(screen.getByTitle('Кредиты')).toHaveTextContent((12840 - 1800).toLocaleString('ru-RU').replace(/\u00a0/g, ' '))
  expect(screen.getByText('На складе').parentElement).toHaveTextContent('На складе0')

  await user.click(screen.getByRole('tab', { name: 'Корабль' }))
  await user.click(screen.getByRole('tab', { name: 'Сканер' }))
  await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
  await user.click(screen.getByRole('button', { name: 'Установить' }))
  expect(screen.getByText('Сканер MK II установлен')).toBeInTheDocument()
  expect(screen.getByRole('button', { name: /Сканер MK I/ })).toBeInTheDocument()

  await user.click(screen.getByRole('button', { name: 'Взлететь' }))
  const scene = screen.getByRole('group', { name: 'Объекты тактической сцены' })
  const pirates = within(scene).getAllByRole('button', { name: 'Выбрать Ржавый' }).filter((target) => target.classList.contains('space-object'))
  expect(pirates).toHaveLength(1)
  await user.click(pirates[0])
  await user.click(within(scene).getByRole('button', { name: 'Сканер I' }))
  expect(screen.getByText('Импульсный лазер')).toBeInTheDocument()
  expect(screen.queryByText('Мощность сканера 55 ниже защиты цели 72')).not.toBeInTheDocument()
})

import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it } from 'vitest'
import App from './App'

afterEach(cleanup)

const scene = () => screen.getByRole('group', { name: 'Объекты тактической сцены' })
const sceneTargets = (name: string) => within(scene()).queryAllByRole('button', { name })
  .filter((target) => target.classList.contains('space-object'))
const sceneTarget = (name: string) => {
  const targets = sceneTargets(name)
  expect(targets).toHaveLength(1)
  return targets[0]
}
const endTurn = () => screen.getByRole('button', { name: 'Завершить ход Space' })

async function landOnEarth(user: ReturnType<typeof userEvent.setup>) {
  await user.click(within(scene()).getByRole('button', { name: 'Маршрут' }))
  await user.click(endTurn())
  await user.click(endTurn())
  await user.click(within(scene()).getByRole('button', { name: 'Сесть' }))
}

describe('final wave App integration', () => {
  it('uses installed weapon MK III stats in the real rail and damage resolution', async () => {
    const user = userEvent.setup()
    render(<App />)
    await landOnEarth(user)
    await user.click(screen.getByRole('tab', { name: 'Оборудование' }))
    await user.click(screen.getByRole('button', { name: /Лазер MK III/ }))
    await user.click(screen.getByRole('button', { name: 'Купить в трюм' }))
    await user.click(screen.getByRole('button', { name: 'Да' }))
    await user.click(screen.getByRole('tab', { name: 'Корабль' }))
    await user.click(screen.getByRole('tab', { name: 'Оружие 2' }))
    await user.click(screen.getByRole('button', { name: /Лазер MK III/ }))
    await user.click(screen.getByRole('button', { name: 'Установить' }))
    await user.click(screen.getByRole('button', { name: 'Взлететь' }))

    await user.click(within(scene()).getByRole('button', { name: 'Оружие W' }))
    const rail = screen.getByTestId('layout-space-panel-space-weapons')
    const laser = within(rail).getByRole('button', { name: /^Слот 2 Лазер MK III/ })
    expect(laser).toHaveTextContent('Урон 22 · Дальность 1500 км')
    expect(laser).toHaveTextContent('Энергетический')
    await user.click(laser)
    await user.click(sceneTarget('Выбрать Ржавый'))
    await user.click(endTurn())
    expect(within(scene()).getByText('Корпус 42 / 64')).toBeVisible()
  })

  it('does not duplicate installed engine speed in navigation HUD', async () => {
    const user = userEvent.setup()
    render(<App />)
    await landOnEarth(user)
    await user.click(screen.getByRole('tab', { name: 'Оборудование' }))
    await user.click(screen.getByRole('button', { name: /Двигатель MK III/ }))
    await user.click(screen.getByRole('button', { name: 'Купить в трюм' }))
    await user.click(screen.getByRole('button', { name: 'Да' }))
    await user.click(screen.getByRole('tab', { name: 'Корабль' }))
    await user.click(screen.getByRole('tab', { name: 'Двигатель' }))
    await user.click(screen.getByRole('button', { name: /Двигатель MK III/ }))
    await user.click(screen.getByRole('button', { name: 'Установить' }))
    await user.click(screen.getByRole('button', { name: 'Взлететь' }))
    await user.click(within(scene()).getByRole('button', { name: 'Маршрут' }))

    expect(screen.queryByText('320 км/с')).not.toBeInTheDocument()
  })

  it('renders only local Vega objects and clears stale rail assignments after jump', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(within(scene()).getByRole('button', { name: 'Оружие W' }))
    await user.click(sceneTarget('Выбрать Ржавый'))
    await user.click(screen.getByRole('button', { name: 'Карта M' }))
    await user.click(screen.getByRole('button', { name: 'Проложить к точке перехода' }))
    await user.click(endTurn())
    await user.click(endTurn())
    await user.click(within(scene()).getByRole('button', { name: 'Прыжок' }))

    expect(screen.getByRole('region', { name: 'Тактическая сцена системы vega' })).toBeVisible()
    expect(sceneTargets('Выбрать Земля')).toHaveLength(0)
    expect(sceneTargets('Выбрать Ржавый')).toHaveLength(0)
    expect(sceneTargets('Выбрать Вега')).toHaveLength(0)
    expect(sceneTarget('Выбрать Анклав')).toBeVisible()
    expect(sceneTarget('Выбрать Клинок')).toBeVisible()
    const rail = screen.getByTestId('layout-space-panel-space-weapons')
    expect(within(rail).getByRole('button', { name: /^Слот 1 Лазер MK II/ })).toHaveTextContent('Цель: не назначена')
  })
})

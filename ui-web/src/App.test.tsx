import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it } from 'vitest'
import App from './App'

afterEach(cleanup)

const scene = () => screen.getByRole('group', { name: 'Объекты тактической сцены' })
const sceneTarget = (name: string) => {
  const targets = within(scene()).getAllByRole('button', { name }).filter((target) => target.classList.contains('space-object'))
  expect(targets).toHaveLength(1)
  return targets[0]
}

describe('Task 4 overlay integration', () => {
  it('opens the galaxy map and routes to the Vega jump point through the reducer', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.keyboard('m')
    expect(screen.getByRole('dialog', { name: 'Галактическая карта' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Проложить к точке перехода' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByText('Маршрут: Вега · 2 ход.')).toBeInTheDocument()
  })

  it('connects communication to pilot trading and scanning to the exact failure reason', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(sceneTarget('Выбрать Мирка'))
    await user.click(within(scene()).getByRole('button', { name: 'Связь T' }))
    await user.click(screen.getByRole('button', { name: 'Торговать' }))
    const tradeDialog = screen.getByRole('dialog', { name: 'Торговля с пилотом' })
    expect(tradeDialog).toBeInTheDocument()
    expect(screen.getByText('Мирка · нейтральный пилот')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Пищевые блоки' }))
    await user.click(screen.getByRole('button', { name: 'Подтвердить покупку' }))
    expect(screen.getByText('Куплено: Пищевые блоки ×1')).toBeInTheDocument()
    expect(screen.getByTitle('Кредиты')).toHaveTextContent((12840 - 40).toLocaleString('ru-RU').replace(/\u00a0/g, ' '))
    await user.click(screen.getByRole('button', { name: 'Продажа' }))
    await user.click(screen.getByRole('button', { name: 'Max' }))
    expect(screen.getByRole('spinbutton', { name: 'Количество' })).toHaveValue(7)
    await user.click(screen.getByRole('button', { name: 'Покупка' }))
    await user.click(screen.getByRole('button', { name: 'Max' }))
    expect(screen.getByRole('spinbutton', { name: 'Количество' })).toHaveValue(19)
    expect(screen.queryByText('Обмен товарами с пилотом пока недоступен: торговые команды ещё не подключены')).not.toBeInTheDocument()

    await user.keyboard('{Escape}')
    await user.click(sceneTarget('Выбрать Ржавый'))
    await user.click(within(scene()).getByRole('button', { name: 'Сканер I' }))
    expect(screen.getByRole('dialog', { name: 'Сканер' })).toBeInTheDocument()
    expect(screen.getByText('Мощность сканера 55 ниже защиты цели 72')).toBeInTheDocument()
  })

  it('opens read-only planet prices from space', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('button', { name: 'Цены' }))
    expect(screen.getByRole('dialog', { name: 'Цены планеты' })).toBeInTheDocument()
    expect(screen.getByText('Цены доступны при посадке')).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Купить|Продать/ })).not.toBeInTheDocument()
  })

  it('trades in the separate planetary market mode without opening an overlay', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.click(screen.getByRole('button', { name: 'Маршрут' }))
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    await user.click(screen.getByRole('button', { name: 'Сесть' }))
    await user.click(screen.getByRole('tab', { name: 'Товарный рынок' }))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
    expect(screen.getByRole('heading', { level: 1, name: 'Товарный рынок' })).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: 'Пищевые блоки' }))
    await user.click(screen.getByRole('button', { name: 'Подтвердить покупку' }))
    expect(screen.getByText('Куплено: Пищевые блоки ×1')).toBeInTheDocument()
    expect(screen.getByTitle('Кредиты')).toHaveTextContent((12840 - 40).toLocaleString('ru-RU').replace(/\u00a0/g, ' '))
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument()
  })

  it('reopens the map after jumping and explains why the return route is unavailable', async () => {
    const user = userEvent.setup()
    render(<App />)
    await user.keyboard('m')
    await user.click(screen.getByRole('button', { name: 'Проложить к точке перехода' }))
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))
    await user.click(screen.getByRole('button', { name: 'Завершить ход Space' }))

    await user.keyboard('m')
    let dialog = screen.getByRole('dialog', { name: 'Галактическая карта' })
    await user.click(within(dialog).getByRole('button', { name: 'Прыжок' }))
    expect(screen.getByText('Прыжок выполнен · прибытие через точку Вега')).toBeInTheDocument()
    await user.keyboard('{Escape}')

    await user.keyboard('m')
    dialog = screen.getByRole('dialog', { name: 'Галактическая карта' })
    await user.click(within(dialog).getByRole('button', { name: /^Сол/ }))
    expect(within(dialog).getByRole('button', { name: 'Обратный маршрут недоступен' })).toBeDisabled()
    expect(within(dialog).getByText('Обратный маршрут к Солу недоступен в демо: задан только переход Сол → Вега')).toBeInTheDocument()
  })
})

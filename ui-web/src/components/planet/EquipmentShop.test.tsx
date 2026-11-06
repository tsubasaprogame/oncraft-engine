import { act, cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { initialGameState } from '../../data/demo'
import { EquipmentShop } from './EquipmentShop'

afterEach(cleanup)

describe('EquipmentShop', () => {
  it('requires explicit confirmation before buying the selected module', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<EquipmentShop state={initialGameState} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
    await user.click(screen.getByRole('button', { name: 'Купить в трюм' }))

    const confirmation = screen.getByRole('dialog', { name: 'Покупка модуля' })
    expect(confirmation).toHaveTextContent('Вы хотите купить?')
    expect(confirmation).toHaveTextContent('Сканер MK II')
    expect(dispatch).not.toHaveBeenCalled()

    await user.click(screen.getByRole('button', { name: 'Нет' }))
    expect(screen.queryByRole('dialog', { name: 'Покупка модуля' })).not.toBeInTheDocument()
    expect(dispatch).not.toHaveBeenCalled()

    await user.click(screen.getByRole('button', { name: 'Купить в трюм' }))
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog', { name: 'Покупка модуля' })).not.toBeInTheDocument()
    expect(dispatch).not.toHaveBeenCalled()

    await user.click(screen.getByRole('button', { name: 'Купить в трюм' }))
    await user.click(screen.getByRole('button', { name: 'Да' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/buy', moduleId: 'scanner-mk2' })
  })

  it('shows live module details on hover', async () => {
    const user = userEvent.setup()
    render(<EquipmentShop state={initialGameState} dispatch={vi.fn()} />)
    const scanner = screen.getByRole('button', { name: /Сканер MK II/ })

    await user.hover(scanner)

    const preview = within(scanner).getByRole('tooltip')
    expect(preview).toHaveTextContent('Сканер MK II')
    expect(preview).toHaveTextContent('Мощность')
    expect(preview).toHaveTextContent('72')
    expect(preview).toHaveTextContent('1 800')
  })

  it('buys the selected module into cargo without installing it', async () => {
    const dispatch = vi.fn()
    const user = userEvent.setup()
    render(<EquipmentShop state={initialGameState} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
    await user.click(screen.getByRole('button', { name: 'Купить в трюм' }))
    await user.click(screen.getByRole('button', { name: 'Да' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/buy', moduleId: 'scanner-mk2' })
    expect(dispatch).not.toHaveBeenCalledWith(expect.objectContaining({ type: 'module/install' }))
  })

  it('lists only priced stock with slot, condition, stock, and price', async () => {
    const user = userEvent.setup()
    render(<EquipmentShop state={initialGameState} dispatch={vi.fn()} />)
    const scanner = screen.getByRole('button', { name: /Сканер MK II/ })
    expect(scanner).toHaveTextContent('Сканер')
    expect(scanner).toHaveTextContent('96%')
    expect(scanner).toHaveTextContent('1')
    expect(scanner).toHaveTextContent('1800')
    expect(screen.queryByRole('button', { name: /Лазер MK II(?!I)/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Двигатель MK II(?!I)/ })).not.toBeInTheDocument()

    await user.click(screen.getByRole('button', { name: 'Сканеры' }))
    expect(screen.getByRole('button', { name: /Сканер MK II/ })).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Лазер MK III/ })).not.toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /Двигатель MK III/ })).not.toBeInTheDocument()
  })

  it('compares selected scanner stats with the installed reference', async () => {
    const user = userEvent.setup()
    render(<EquipmentShop state={initialGameState} dispatch={vi.fn()} />)
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
    const inspector = screen.getByRole('complementary', { name: 'Сравнение модуля' })
    expect(within(inspector).getByText('Сканер MK I')).toBeInTheDocument()
    const power = within(inspector).getByRole('row', { name: /Мощность/ })
    expect(power).toHaveTextContent('72')
    expect(power).toHaveTextContent('55')
    expect(power).toHaveTextContent('+17')
    const range = within(inspector).getByRole('row', { name: /Дальность/ })
    expect(range).toHaveTextContent('8000')
    expect(range).toHaveTextContent('6000')
    expect(range).toHaveTextContent('+2000')
  })

  it('explains insufficient credits and zero stock next to disabled buying', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const { rerender } = render(<EquipmentShop state={{ ...initialGameState, credits: 0 }} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
    expect(screen.getByRole('button', { name: 'Купить в трюм' })).toBeDisabled()
    expect(screen.getByText(/Недостаточно кредитов/)).toBeVisible()

    const soldOut = {
      ...initialGameState,
      modules: initialGameState.modules.map((module) => module.id === 'scanner-mk2' ? { ...module, stock: 0 } : module),
    }
    rerender(<EquipmentShop state={soldOut} dispatch={dispatch} />)
    expect(screen.getByRole('button', { name: 'Купить в трюм' })).toBeDisabled()
    expect(screen.getByText('Нет на складе')).toBeVisible()
    expect(dispatch).not.toHaveBeenCalled()
  })

  it('disables buying with the shared reason when a module would exceed cargo capacity', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const state = {
      ...initialGameState,
      cargoModules: [],
      commodities: initialGameState.commodities.map((item) => ({ ...item, owned: item.id === 'food' ? 42 : 0 })),
    }
    render(<EquipmentShop state={state} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))

    expect(screen.getByRole('button', { name: 'Купить в трюм' })).toBeDisabled()
    expect(screen.getByText('Недостаточно места в трюме: модуль занимает 4 ед.')).toBeVisible()
    expect(dispatch).not.toHaveBeenCalledWith(expect.objectContaining({ type: 'module/buy' }))
  })

  it('opens the ship cargo without installing the selected module', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    render(<EquipmentShop state={initialGameState} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: 'Корабль / трюм' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'planet/mode', mode: 'ship' })
    expect(dispatch).not.toHaveBeenCalledWith(expect.objectContaining({ type: 'module/install' }))
  })

  it('registers its real selection, purchase reason, and actions', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const registerLocal = vi.fn()
    render(<EquipmentShop state={initialGameState} dispatch={dispatch} registerLocal={registerLocal} />)
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))

    expect(registerLocal).toHaveBeenCalled()
    const local = registerLocal.mock.lastCall?.[0]
    expect(local.getEquipmentSelection()).toEqual({
      moduleId: 'scanner-mk2',
      unavailableReason: null,
      category: 'all',
      visibleModuleIds: ['laser-mk3', 'scanner-mk2', 'engine-mk3', 'pulse-mk2'],
    })
    act(() => local.confirm())
    await user.click(screen.getByRole('button', { name: 'Да' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/buy', moduleId: 'scanner-mk2' })
  })

  it('resets an explicit selection when standalone filters change', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const fallback = initialGameState.modules.find((module) => module.slot === 'weapon' && module.price > 0)!
    render(<EquipmentShop state={initialGameState} dispatch={dispatch} />)
    await user.click(screen.getByRole('button', { name: /Сканер MK II/ }))
    await user.click(screen.getByRole('button', { name: 'Оружие' }))

    const inspector = screen.getByRole('complementary', { name: 'Сравнение модуля' })
    expect(within(inspector).getByRole('heading', { name: fallback.name })).toBeInTheDocument()
    await user.click(within(inspector).getByRole('button', { name: 'Купить в трюм' }))
    await user.click(screen.getByRole('button', { name: 'Да' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/buy', moduleId: fallback.id })
    expect(dispatch).not.toHaveBeenCalledWith({ type: 'module/buy', moduleId: 'scanner-mk2' })
  })

  it('selects and confirms a bound module outside the active filter', async () => {
    const user = userEvent.setup()
    const dispatch = vi.fn()
    const registerLocal = vi.fn()
    render(<EquipmentShop state={initialGameState} dispatch={dispatch} registerLocal={registerLocal} />)
    await user.click(screen.getByRole('button', { name: 'Сканеры' }))
    const local = registerLocal.mock.lastCall?.[0]

    act(() => local.selectModule('laser-mk3'))
    const updated = registerLocal.mock.lastCall?.[0]
    expect(updated.getEquipmentSelection()).toEqual({
      moduleId: 'laser-mk3',
      unavailableReason: null,
      category: 'scanner',
      visibleModuleIds: ['scanner-mk2'],
    })
    act(() => updated.confirm())
    await user.click(screen.getByRole('button', { name: 'Да' }))
    expect(dispatch).toHaveBeenCalledWith({ type: 'module/buy', moduleId: 'laser-mk3' })
    expect(dispatch).not.toHaveBeenCalledWith({ type: 'module/buy', moduleId: 'scanner-mk2' })
  })
})

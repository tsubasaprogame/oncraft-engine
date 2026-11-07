import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, expect, it, vi } from 'vitest'
import { InterfaceProvider, useInterface } from './InterfaceContext'
import { createDefaultInterfaceDocument } from './schema'
import { InterfaceTestHarness } from './testHarness'

afterEach(() => {
  cleanup()
  vi.restoreAllMocks()
})

function InterfaceProbe() {
  const { state, editing, selectedItemId, startEdit, finishEdit, selectItem } = useInterface()
  return (
    <div>
      <output aria-label="layout state">{JSON.stringify({
        document: state.present,
        version: state.present.version,
        themeId: state.present.themeId,
        editing: state.editing,
        selectedItemId: state.selectedItemId,
        past: state.past.length,
        future: state.future.length,
      })}</output>
      {state.notice && <span role="alert">{state.notice}</span>}
      <span data-testid="editing">{String(editing)}</span>
      <span data-testid="selected">{selectedItemId ?? 'none'}</span>
      <button type="button" onClick={startEdit}>Start edit</button>
      <button type="button" onClick={finishEdit}>Finish edit</button>
      <button type="button" onClick={() => selectItem('command-1')}>Select command</button>
      <button type="button" onClick={() => selectItem(null)}>Clear selection</button>
    </div>
  )
}

it('owns document, edit mode, and selection through the real layout reducer', async () => {
  const user = userEvent.setup()
  const initialDocument = { ...createDefaultInterfaceDocument(), themeId: 'minimal' as const }
  render(<InterfaceProvider initialDocument={initialDocument} initialEditing><InterfaceProbe /></InterfaceProvider>)

  expect(screen.getByTestId('editing')).toHaveTextContent('true')
  expect(JSON.parse(screen.getByLabelText('layout state').textContent ?? '{}')).toMatchObject({
    version: 1,
    themeId: 'minimal',
    editing: true,
    selectedItemId: null,
    past: 0,
    future: 0,
  })

  await user.click(screen.getByRole('button', { name: 'Select command' }))
  expect(screen.getByTestId('selected')).toHaveTextContent('command-1')
  await user.click(screen.getByRole('button', { name: 'Clear selection' }))
  expect(screen.getByTestId('selected')).toHaveTextContent('none')
  await user.click(screen.getByRole('button', { name: 'Finish edit' }))
  expect(screen.getByTestId('editing')).toHaveTextContent('false')
  await user.click(screen.getByRole('button', { name: 'Start edit' }))
  expect(screen.getByTestId('editing')).toHaveTextContent('true')

  expect(JSON.parse(screen.getByLabelText('layout state').textContent ?? '{}')).toMatchObject({ past: 0, future: 0 })
})

it('falls back to defaults and reports a throwing default localStorage getter', () => {
  vi.spyOn(window, 'localStorage', 'get').mockImplementation(() => {
    throw new Error('storage access denied')
  })

  render(<InterfaceProvider><InterfaceProbe /></InterfaceProvider>)

  expect(JSON.parse(screen.getByLabelText('layout state').textContent ?? '{}')).toMatchObject({
    document: createDefaultInterfaceDocument(),
    past: 0,
    future: 0,
  })
  expect(screen.getByRole('alert')).toHaveTextContent('Не удалось прочитать сохранённый интерфейс')
})

it('throws a clear error when the interface hook is outside its provider', () => {
  const consoleError = vi.spyOn(console, 'error').mockImplementation(() => undefined)
  expect(() => render(<InterfaceProbe />)).toThrow('useInterface must be used within InterfaceProvider')
  consoleError.mockRestore()
})

it('starts the shared harness with a real provider and game shell', async () => {
  const gameDispatch = vi.fn()
  const user = userEvent.setup()
  render(<InterfaceTestHarness
    initialEditing
    dispatch={gameDispatch}
    screenId="planet"
    withEditor
  >
    {({ dispatch }) => (
      <>
        <InterfaceProbe />
        <button type="button" onClick={() => dispatch({ type: 'turn/end' })}>Game dispatch</button>
      </>
    )}
  </InterfaceTestHarness>)

  expect(screen.getByTestId('game-shell')).toHaveAttribute('data-screen-id', 'planet')
  expect(screen.getByTestId('editing')).toHaveTextContent('true')
  await user.click(screen.getByRole('button', { name: 'Game dispatch' }))
  expect(gameDispatch).toHaveBeenCalledWith({ type: 'turn/end' })
})

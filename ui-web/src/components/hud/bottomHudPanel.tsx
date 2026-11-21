import type { PanelDefinition } from '../../ui/panels'
import { Body, Center, Footer } from './BottomHudSlots'

/** Нижний HUD как панель раскладки. */
export const bottomHudPanel: PanelDefinition = {
  id: 'hud.bottom',
  label: 'Нижний HUD',
  description: 'Корпус корабля, статус маршрута и действия хода',
  icon: null,
  minWidth: 12,
  minHeight: 2,
  render: (context) => (
    <footer className="bottom-hud">
      <Body state={context.state} dispatch={context.dispatch} />
      <Center state={context.state} dispatch={context.dispatch} />
      <Footer state={context.state} dispatch={context.dispatch} />
    </footer>
  ),
}

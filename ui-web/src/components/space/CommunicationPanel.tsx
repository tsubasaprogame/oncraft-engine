import { useState } from 'react'
import { MessageCircle } from 'lucide-react'
import { targetInSystem } from '../../data/demo'
import type { Dispatch, GameState } from '../../types'

interface CommunicationPanelProps {
  state: GameState
  dispatch: Dispatch
}

export function CommunicationPanel({ state, dispatch }: CommunicationPanelProps) {
  const target = targetInSystem(state.systemId, state.selectedTargetId, state.targets)
  const isPilot = target?.targetType === 'ship' && (state.targetHull[target.id] ?? target.maxHull) > 0
  const [reply, setReply] = useState<string | null>(null)
  const [robberyPending, setRobberyPending] = useState(false)

  if (!target || !isPilot) {
    return <p className="overlay-note">Для связи выберите торговца или корсара</p>
  }

  const isTrader = target.id === 'trader'
  const intention = isTrader ? 'Обмен маршрутами и торговля' : 'Враждебный контакт и требование груза'
  const transcript = reply ?? (isTrader
    ? 'Мирка: На связи. Могу поделиться маршрутом, ценами или товаром.'
    : `${target.name}: Канал открыт. Говори быстро, пока мои пушки молчат.`)

  return (
    <div className="communication-layout">
      <aside className="communication-speaker">
        <span className={`speaker-signal ${target.hostile ? 'hostile' : ''}`}><MessageCircle size={30} /></span>
        <span className="eyebrow">Выбранный пилот</span>
        <h3>{target.name}</h3>
        <p>{target.faction}</p>
        <dl className="data-list">
          <div><dt>Тип</dt><dd>{target.kind}</dd></div>
          <div><dt>Намерение</dt><dd>{intention}</dd></div>
        </dl>
      </aside>

      <div className="communication-main">
        <section className="communication-transcript" aria-label="Запись переговоров" aria-live="polite">
          <span className="eyebrow">Транскрипт</span>
          <p>{transcript}</p>
        </section>

        <div className="communication-choices" aria-label="Варианты ответа">
          {isTrader ? (
            <>
              <button type="button" onClick={() => setReply('Мирка: До Веги 2 ход. Полные цены доступны в планетарной сводке.')}>
                Маршрут и цены
              </button>
              <button type="button" onClick={() => dispatch({ type: 'overlay/open', overlay: 'pilotTrade' })}>
                Торговать
              </button>
              <button type="button" onClick={() => setReply('Союз недоступен в демо: репутация и отношения пилота не изменяются')}>
                Предложить союз
              </button>
            </>
          ) : (
            <>
              <button type="button" onClick={() => { setRobberyPending(false); setReply('Прекращение атаки недоступно в демо: переговоры не изменяют состояние боя') }}>
                Прекратить атаку
              </button>
              <button type="button" onClick={() => { setRobberyPending(true); setReply('Требуется второе подтверждение. Ограбление в демо недоступно: груз и кредиты не изменятся') }}>
                Угроза и ограбление
              </button>
              {robberyPending && (
                <button type="button" className="danger-button" onClick={() => { setRobberyPending(false); setReply('Ограбление недоступно в демо: груз и кредиты не изменены') }}>
                  Подтвердить ограбление
                </button>
              )}
            </>
          )}
          <button type="button" className="communication-leave" onClick={() => dispatch({ type: 'overlay/close' })}>
            Завершить связь
          </button>
        </div>
      </div>
    </div>
  )
}

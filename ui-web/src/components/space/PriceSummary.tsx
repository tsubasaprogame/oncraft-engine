import type { Commodity } from '../../types'

export function PriceSummary({ commodities }: { commodities: Commodity[] }) {
  return (
    <div className="price-summary">
      <p className="overlay-note">Цены доступны при посадке</p>
      <div className="price-table-scroll">
        <table aria-label="Сводка цен">
          <thead>
            <tr><th>Товар</th><th>Покупка</th><th>Продажа</th><th>Склад</th><th>Тренд</th></tr>
          </thead>
          <tbody>
            {commodities.map((commodity) => (
              <tr key={commodity.id}>
                <th scope="row">
                  {commodity.name}
                  {!commodity.legal && <small className="restricted-label">Запрещённый товар</small>}
                </th>
                <td>{commodity.price} кр.</td>
                <td>{commodity.sellPrice} кр.</td>
                <td>{commodity.stock} шт.</td>
                <td className={commodity.trend >= 0 ? 'price-up' : 'price-down'}>{commodity.trend > 0 ? '+' : ''}{commodity.trend}%</td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
    </div>
  )
}

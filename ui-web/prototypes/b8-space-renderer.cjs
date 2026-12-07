(function (root, factory) {
  const api = factory()
  if (typeof module === 'object' && module.exports) module.exports = api
  else root.B8SpaceRenderer = api
})(typeof globalThis !== 'undefined' ? globalThis : this, function () {
  const escapeHtml = value => String(value).replace(/[&<>"']/g, character => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' })[character])
  const distance = value => value.toLocaleString('ru-RU') + ' км'

  function shell(object, name, kind, content, metaX, metaY) {
    const id = escapeHtml(object.id)
    return `<g class="space-object" data-space-target="${id}" role="button" tabindex="0" aria-label="Выбрать ${escapeHtml(name)}" transform="translate(${object.position.x} ${object.position.y})" onclick="selectSpaceTarget('${id}')" onkeydown="if(event.key==='Enter'||event.key===' '){event.preventDefault();selectSpaceTarget('${id}')}">${content}<text class="object-meta" data-space-kind x="${metaX}" y="${metaY}">${escapeHtml(kind)} · ${distance(object.distanceKm)}</text></g>`
  }

  function renderPlanet(object, name, kind) {
    return shell(object, name, kind, `<path class="target-brackets" d="M-228-133v-22h24M204-155h24v22M228 155v22h-24M-204 177h-24v-22" fill="none" stroke="var(--accent)" stroke-opacity=".7"/><text class="object-label" x="-115" y="240">${escapeHtml(name.toUpperCase())}</text>`, -115, 257)
  }

  function renderTrader(object, name, kind) {
    return shell(object, name, kind, `<rect x="-102" y="-48" width="204" height="154" fill="transparent"/><path d="M-54 0l30-13h57l34 13-34 13h-57z" fill="var(--space-ship-hull)" stroke="var(--space-metal-mid)" stroke-opacity=".55"/><path d="M-20-13L2-29l25 16M-20 13L2 29l25-16" fill="var(--space-ship-shadow)" stroke="var(--space-metal-mid)"/><rect x="-5" y="-5" width="35" height="10" fill="var(--space-ship-glass)" opacity=".55"/><path class="space-ship-detail" d="M-39 0H43M-17-10L2 0-17 10M31-10L45 0 31 10" fill="none" stroke="var(--scene-ship-seam)" stroke-width="1"/><path class="space-ship-detail" d="M-48-5L-22-11H27" fill="none" stroke="var(--scene-ship-highlight)" stroke-opacity=".52" stroke-width="1.2"/><circle class="space-ship-detail" cx="-54" cy="0" r="3" fill="var(--scene-ship-engine)" opacity=".72"/><path d="M-55 0h-45" stroke="var(--accent)" stroke-opacity=".3"/><circle class="ship-light" cx="45" cy="0" r="2.5" fill="#d0b979"/><path class="target-brackets" d="M-77-37h-14v14M77-37h14v14M91 37v14H77M-91 37v14h14" fill="none" stroke="var(--accent)" stroke-opacity=".7"/><text class="object-label" x="-72" y="61">${escapeHtml(name.toUpperCase())}</text><text id="target-weapons-${escapeHtml(object.id)}" class="object-weapons" x="-72" y="94"></text>`, -72, 77)
  }

  function renderPatrol(object, name, kind) {
    return shell(object, name, kind, `<rect x="-78" y="-40" width="156" height="136" fill="transparent"/><path d="M-37 0l24-9h32l26 9-26 9h-32z" fill="var(--space-ship-hull)" stroke="var(--space-metal-light)" stroke-opacity=".55"/><path d="M-8-9L8-22l14 13M-8 9L8 22l14-13" fill="var(--space-ship-shadow)"/><path class="space-ship-detail" d="M-25 0H31M-5-7L9 0-5 7" fill="none" stroke="var(--scene-ship-seam)" stroke-width="1"/><path class="space-ship-detail" d="M-30-3L-10-7H16" fill="none" stroke="var(--scene-ship-highlight)" stroke-opacity=".5"/><circle class="space-ship-detail" cx="-36" cy="0" r="2.4" fill="var(--scene-ship-engine)" opacity=".72"/><circle class="ship-light" cx="25" cy="0" r="2" fill="#d0b979"/><path class="target-brackets" d="M-55-29h-11v11M55-29h11v11M66 29v11H55M-66 29v11h11" fill="none" stroke="var(--accent)" stroke-opacity=".7"/><text class="object-label" x="-48" y="51">${escapeHtml(name.toUpperCase())}</text><text id="target-weapons-${escapeHtml(object.id)}" class="object-weapons" x="-48" y="83"></text>`, -48, 66)
  }

  function renderObject(object, text) {
    const [labelGroup, labelKey] = object.labelKey.split('.')
    const [kindGroup, kindKey] = object.kindKey.split('.')
    const name = text[labelGroup][labelKey]
    const kind = text[kindGroup][kindKey]
    if (object.type === 'planet') return renderPlanet(object, name, kind)
    if (object.type === 'trader') return renderTrader(object, name, kind)
    if (object.type === 'patrol') return renderPatrol(object, name, kind)
    throw new Error(`Unsupported space object type: ${object.type}`)
  }

  return { renderObject }
})

let activePicker

export function claimPicker(owner, close) {
  if (activePicker?.owner !== owner) activePicker?.close(false)
  activePicker = { owner, close }
}
export function releasePicker(owner) { if (activePicker?.owner === owner) activePicker = undefined }

export function pickerViewport(win = window) {
  const viewport = win.visualViewport
  const zoom = Math.abs((viewport?.scale || 1) - 1) > .05
  const height = zoom ? win.innerHeight : Math.min(win.innerHeight, viewport?.height || win.innerHeight)
  return { width: win.innerWidth, height, top: zoom ? 0 : Math.max(0, viewport?.offsetTop || 0) }
}
export function controlPopupPosition(rect, viewport, desiredHeight, preferredWidth = 352) {
  const width = Math.max(160, Math.min(preferredWidth, viewport.width - 24))
  const available = Math.max(0, viewport.height - 24)
  const height = Math.min(desiredHeight, available)
  const phone = viewport.width <= 600
  const below = rect.bottom + 8
  const proposed = phone ? viewport.top + viewport.height - height - 12 : below + height <= viewport.top + viewport.height - 12 ? below : rect.top - height - 8
  return { width: `${width}px`, left: `${Math.max(12, Math.min(rect.left, viewport.width - width - 12))}px`,
    top: `${Math.max(viewport.top + 12, Math.min(proposed, viewport.top + viewport.height - height - 12))}px`, maxHeight: `${available}px` }
}
export function nextEnabledOption(items, active, delta) {
  if (!items.length) return -1
  for (let n = 1; n <= items.length; n++) {
    const index = (active + delta * n + items.length * 2) % items.length
    if (!items[index].disabled) return index
  }
  return -1
}
export function nativeOptions(select) {
  return Array.from(select?.options || [], (option, index) => ({ index, label: option.label || option.textContent || '',
    group: option.parentElement?.tagName === 'OPTGROUP' ? option.parentElement.label || '' : '',
    disabled: option.disabled || option.parentElement?.disabled === true, selected: option.selected }))
}
export function rawOptionValue(option) { return option && '_value' in option ? option._value : option?.value }
export function scrollOptionIntoView(list, option) {
  if (!list || !option) return
  const top = option.offsetTop - list.offsetTop, bottom = top + option.offsetHeight
  if (top < list.scrollTop) list.scrollTop = top
  else if (bottom > list.scrollTop + list.clientHeight) list.scrollTop = bottom - list.clientHeight
}
export function timeMinutes(value) {
  if (typeof value !== 'string' || !/^\d{2}:\d{2}$/.test(value)) return null
  const [hour, minute] = value.split(':').map(Number)
  return hour < 24 && minute < 60 ? hour * 60 + minute : null
}
export function timeAllowed(value, { min = '', max = '', step = 60 } = {}) {
  const minutes = timeMinutes(value)
  if (minutes === null) return false
  const first = timeMinutes(min), last = timeMinutes(max)
  if (first !== null && last !== null && first > last) {
    if (minutes < first && minutes > last) return false
  } else if (first !== null && minutes < first || last !== null && minutes > last) return false
  return step === 'any' || !Number.isFinite(Number(step)) || Number(step) <= 0 || ((minutes - (first ?? 0)) * 60) % Number(step) === 0
}

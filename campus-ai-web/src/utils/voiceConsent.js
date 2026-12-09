// New destination requires a new explicit choice; browser-only consent is not reused.
const VERSION = 2
const PREFIX = 'campthink.voice.consent.glm-asr.v2:'
// Explicit choices survive component/conversation remounts even if a WebView
// refuses persistent storage. This cache contains booleans only, never audio/text.
const pageChoices = new Map()
export function voiceConsentOwner(scope) {
  if (typeof scope !== 'string') return ''
  const match = /^([1-9]\d{0,18}):([1-9]\d{0,18})(?::|$)/.exec(scope)
  return match ? `${match[1]}:${match[2]}` : ''
}
function key(owner) { return /^([1-9]\d{0,18}):([1-9]\d{0,18})$/.test(owner || '') ? PREFIX + owner : '' }
export function readVoiceConsent(storage, owner) {
  const name = key(owner)
  if (!name) return false
  try {
    const raw = storage?.getItem(name)
    if (typeof raw !== 'string' || raw.length > 128) return false
    const value = JSON.parse(raw)
    return value?.version === VERSION && value.allowed === true
  } catch { return false }
}
export function storeVoiceConsent(storage, owner, allowed) {
  const name = key(owner)
  if (!name || !storage) return false
  try {
    if (allowed) {
      const value = JSON.stringify({version:VERSION,allowed:true})
      storage.setItem(name, value)
      return storage.getItem(name) === value
    }
    storage.removeItem(name)
    return storage.getItem(name) == null
  } catch { return false }
}
export function currentVoiceConsent(storage, owner) {
  if (!key(owner)) return false
  return pageChoices.has(owner) ? pageChoices.get(owner) : readVoiceConsent(storage, owner)
}
export function rememberVoiceConsent(storage, owner, allowed) {
  if (!key(owner)) return false
  pageChoices.delete(owner); pageChoices.set(owner, allowed === true)
  if (pageChoices.size > 16) pageChoices.delete(pageChoices.keys().next().value)
  return storeVoiceConsent(storage, owner, allowed)
}
export function refreshVoiceConsent(storage, owner) {
  pageChoices.delete(owner)
  return readVoiceConsent(storage, owner)
}
export function isVoiceConsentStorageEvent(event, owner) {
  return event.key === null || event.key === key(owner)
}

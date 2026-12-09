import { withCheckInDeadline } from '../api/teachingRetry.js'

const databaseName = 'campthink-check-in'
const storeName = 'browser'
const keyName = 'signing-key'
const keyDeadlineMs = 2000
const algorithm = { name: 'ECDSA', namedCurve: 'P-256' }
const signatureAlgorithm = { name: 'ECDSA', hash: 'SHA-256' }
const challengeFormat = /^[0-9]{10}\.[A-Za-z0-9_-]{43}\.[A-Za-z0-9_-]{43}$/
let pendingKeyLoad

export class CheckInBrowserKeyUnavailable extends Error {
  constructor() {
    super('无法读取签到密钥')
  }
}

export function withoutCheckInBrowserKey(desk, deviceKeyMissing) {
  return {
    ...desk,
    deviceReady: false,
    browserVerified: false,
    signingContext: null,
    deviceVerificationUnavailable: true,
    deviceKeyMissing,
  }
}

function openKeyStore(indexedDB, create, signal) {
  signal.throwIfAborted()
  return new Promise((resolve, reject) => {
    const request = indexedDB.open(databaseName, 1)
    const abort = () => reject(signal.reason)
    signal.addEventListener('abort', abort, { once: true })
    request.onupgradeneeded = () => {
      if (create && !signal.aborted) request.result.createObjectStore(storeName)
      else request.transaction.abort()
    }
    request.onerror = () => {
      signal.removeEventListener('abort', abort)
      reject(request.error)
    }
    request.onsuccess = () => {
      signal.removeEventListener('abort', abort)
      if (signal.aborted) request.result.close()
      else resolve(request.result)
    }
  })
}

function validKey(value) {
  return Boolean(value?.privateKey?.type === 'private' && value.privateKey.extractable === false &&
    value.privateKey.algorithm?.namedCurve === 'P-256' && typeof value.publicKey === 'string')
}

function getOrStore(database, candidate, signal) {
  signal.throwIfAborted()
  return new Promise((resolve, reject) => {
    const tx = database.transaction(storeName, candidate ? 'readwrite' : 'readonly')
    const store = tx.objectStore(storeName)
    const request = store.get(keyName)
    let key
    const abort = () => {
      try { tx.abort() } catch { /* The transaction may have finished before its event was delivered. */ }
      reject(signal.reason)
    }
    const done = () => signal.removeEventListener('abort', abort)
    signal.addEventListener('abort', abort, { once: true })
    request.onsuccess = () => {
      if (signal.aborted) return
      if (validKey(request.result)) key = request.result
      else if (candidate) {
        try {
          store.put(candidate, keyName)
          key = candidate
        } catch (failure) {
          done()
          tx.abort()
          reject(failure)
        }
      }
    }
    tx.oncomplete = () => { done(); resolve(key) }
    tx.onerror = tx.onabort = () => { done(); reject(tx.error) }
  })
}

function base64Url(buffer) {
  const bytes = new Uint8Array(buffer)
  return btoa(String.fromCharCode(...bytes)).replaceAll('+', '-').replaceAll('/', '_').replace(/=+$/, '')
}

async function awaitAvailable(work, signal) {
  if (!signal) return work()
  signal.throwIfAborted()
  let abort
  const interrupted = new Promise((_, reject) => {
    abort = () => reject(signal.reason)
    signal.addEventListener('abort', abort, { once: true })
  })
  try {
    return await Promise.race([interrupted, work()])
  } finally {
    signal.removeEventListener('abort', abort)
  }
}

async function browserKey(create, signal) {
  if (!globalThis.indexedDB || !globalThis.crypto?.subtle) return null
  const database = await openKeyStore(globalThis.indexedDB, create, signal)
  try {
    const stored = await getOrStore(database, undefined, signal)
    if (stored || !create) return stored ?? null
    const { publicKey, privateKey } = await awaitAvailable(
      () => crypto.subtle.generateKey(algorithm, false, ['sign', 'verify']), signal,
    )
    const encoded = base64Url(await awaitAvailable(() => crypto.subtle.exportKey('spki', publicKey), signal))
    // A single read-write transaction chooses the key if another tab created it first.
    return await getOrStore(database, { privateKey, publicKey: encoded }, signal)
  } finally {
    database.close()
  }
}

async function withKeyDigest(key, signal) {
  if (!key) return null
  const base64 = key.publicKey.replaceAll('-', '+').replaceAll('_', '/')
  const bytes = Uint8Array.from(atob(base64), char => char.charCodeAt(0))
  const digest = base64Url(await awaitAvailable(() => crypto.subtle.digest('SHA-256', bytes), signal))
  return { ...key, digest }
}

function loadBrowserKey(create = false) {
  if (pendingKeyLoad) {
    return create && !pendingKeyLoad.create
      ? pendingKeyLoad.result.then(key => key ?? loadBrowserKey(true))
      : pendingKeyLoad.result
  }
  const result = withCheckInDeadline(async signal => withKeyDigest(await browserKey(create, signal), signal),
    undefined, keyDeadlineMs).catch(() => null)
  const load = { create, result }
  pendingKeyLoad = load
  // Share concurrent reads, then release the in-memory reference. Site storage may change between actions.
  void result.then(() => { if (pendingKeyLoad === load) pendingKeyLoad = undefined })
  return load.result
}

function keyMatches(key, expectedDigest) {
  return Boolean(key && (!expectedDigest || key.digest === expectedDigest))
}

export async function canReadCheckInBrowserKey(expectedDigest, signal) {
  const key = await awaitAvailable(() => loadBrowserKey(), signal)
  signal?.throwIfAborted()
  return keyMatches(key, expectedDigest)
}

export async function signCheckInAction({ signingContext, browserKeyDigest }, purpose, lessonId, input, signal) {
  signal?.throwIfAborted()
  if (!/^[A-Za-z0-9_-]{43}$/.test(signingContext ?? '')) throw new Error('请刷新签到页完成设备核验')
  const key = await awaitAvailable(() => loadBrowserKey(), signal)
  signal?.throwIfAborted()
  if (!keyMatches(key, browserKeyDigest)) throw new CheckInBrowserKeyUnavailable()
  const body = JSON.stringify(input)
  const content = new TextEncoder().encode(`Campthink/check-in/action/v1\n${signingContext}\n${purpose}\n${lessonId}\n${body}`)
  let signature
  try {
    signature = await signWithBrowserKey(key, content, signal)
  } catch (error) {
    signal?.throwIfAborted()
    throw new Error('签到设备核验失败，请刷新后重试', { cause: error })
  }
  signal?.throwIfAborted()
  return { body, publicKey: key.publicKey, signature: base64Url(signature) }
}

function signWithBrowserKey(key, content, signal) {
  return withCheckInDeadline(deadline => awaitAvailable(
    () => crypto.subtle.sign(signatureAlgorithm, key.privateKey, content), deadline,
  ), signal, keyDeadlineMs)
}

export async function proveCheckInBrowser(http, signal, isCurrent, { expectedDigest, initialChallenge, includeDesk } = {}) {
  const active = () => {
    if (signal?.aborted || !isCurrent()) throw new DOMException('登录状态已变化，请刷新签到页', 'AbortError')
  }
  active()
  const key = await awaitAvailable(() => loadBrowserKey(!expectedDigest), signal)
  active()
  if (!keyMatches(key, expectedDigest)) return false
  // Older servers and cross-origin responses may omit the first response's challenge header.
  const challenge = typeof initialChallenge === 'string' && challengeFormat.test(initialChallenge)
    ? initialChallenge : (await http.get('/api/teaching/check-in/student/device/challenge', { signal })).data?.challenge
  if (typeof challenge !== 'string') throw new Error('设备核验暂不可用，请刷新')
  let signature
  try {
    signature = await signWithBrowserKey(key, new TextEncoder().encode(challenge), signal)
  } catch {
    active()
    return false
  }
  active()
  const response = await http.post('/api/teaching/check-in/student/device', {
    challenge, publicKey: key.publicKey, signature: base64Url(signature),
  }, { params: includeDesk ? { includeDesk: true } : undefined, signal })
  active()
  return response
}

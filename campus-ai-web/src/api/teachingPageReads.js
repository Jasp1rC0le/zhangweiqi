import { retryBusyTeaching, waitForTeachingRetry } from './teachingRetry.js'

function forCaller(promise, signal) {
  if (!signal) return promise
  return new Promise((resolve, reject) => {
    const cancel = () => reject(signal.reason)
    signal.addEventListener('abort', cancel, { once: true })
    promise.then(resolve, reject).finally(() => signal.removeEventListener('abort', cancel))
  })
}

// The attendance page and its panels share the same server-side read budget.
export function createTeachingPageReads() {
  const entries = new Map()
  const active = new Set()
  let blockedUntil = 0
  let nextReadAt = 0

  function reset() {
    entries.clear()
    for (const controller of active) controller.abort()
    active.clear()
    blockedUntil = nextReadAt = 0
  }

  async function inReadWindow(load, signal) {
    let now = Date.now()
    if (blockedUntil > now || nextReadAt > now) {
      do {
        const slot = Math.max(blockedUntil, nextReadAt)
        nextReadAt = slot + 550
        await waitForTeachingRetry(slot - now, signal)
        now = Date.now()
      } while (blockedUntil > now)
    }
    try {
      return await load(signal)
    } catch (failure) {
      const seconds = Number(failure.response?.headers?.['retry-after'])
      if (!signal.aborted && failure.response?.status === 429 && seconds > 0 && seconds <= 3) {
        blockedUntil = Math.max(blockedUntil, Date.now() + seconds * 1000)
      }
      throw failure
    }
  }

  async function read(key, load, signal, reuseMs = 0) {
    signal?.throwIfAborted()
    const now = Date.now()
    for (const [name, entry] of entries) if (entry.freshUntil <= now) entries.delete(name)
    let entry = entries.get(key)
    if (!entry) {
      const controller = new AbortController()
      active.add(controller)
      entry = { freshUntil: Infinity, callers: 0 }
      const own = entry
      const forget = () => { if (entries.get(key) === own) entries.delete(key) }
      const isCurrent = () => own.callers > 0
      const request = s => inReadWindow(shared => {
        if (!isCurrent()) throw new DOMException('读取已取消', 'AbortError')
        return load(shared)
      }, s)
      own.promise = Promise.resolve()
        .then(() => retryBusyTeaching(request, controller.signal, { readOnly: true, isCurrent }))
        .then(response => {
          controller.signal.throwIfAborted()
          if (reuseMs > 0) own.freshUntil = Date.now() + reuseMs
          else forget()
          return response
        }, failure => { forget(); throw failure })
        .finally(() => active.delete(controller))
      entries.set(key, own)
    }
    entry.callers++
    try { return await forCaller(entry.promise, signal) }
    finally { entry.callers-- }
  }

  return { read, reset, invalidate: () => entries.clear() }
}

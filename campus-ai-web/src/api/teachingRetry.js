export const CHECK_IN_WAIT_MS = 18_000
export const CHECK_IN_RESPONSE_MS = 8_000
export const CHECK_IN_READBACK_MS = 5_000

const CONNECTION_ERRORS = new Set(['ERR_NETWORK', 'ECONNABORTED', 'ETIMEDOUT'])

export function isTeachingAdmissionRejection(failure) {
  return failure?.response?.status === 503
    && failure.response.headers?.['x-campthink-teaching-admission'] === 'rejected'
}

export function waitForTeachingRetry(milliseconds, signal) {
  return new Promise((resolve, reject) => {
    signal?.throwIfAborted()
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', abort)
      resolve()
    }, milliseconds)
    function abort() {
      clearTimeout(timer)
      reject(signal.reason)
    }
    signal?.addEventListener('abort', abort, { once: true })
  })
}

const deadlineError = () => new DOMException('课堂签到连接超时，请重试。', 'TimeoutError')

export async function withCheckInDeadline(request, parent, milliseconds) {
  async function run(signal) {
    try {
      signal.throwIfAborted()
      const response = await request(signal)
      signal.throwIfAborted()
      return response
    } catch (failure) {
      if (!signal.aborted) throw failure
      parent?.throwIfAborted()
      throw deadlineError()
    }
  }

  if (typeof AbortSignal.timeout === 'function' && (!parent || typeof AbortSignal.any === 'function')) {
    const timeout = AbortSignal.timeout(milliseconds)
    return run(parent ? AbortSignal.any([parent, timeout]) : timeout)
  }

  const controller = new AbortController()
  const cancel = () => controller.abort(parent.reason)
  const timer = setTimeout(() => controller.abort(deadlineError()), milliseconds)
  if (parent?.aborted) cancel()
  else parent?.addEventListener('abort', cancel, { once: true })
  try {
    return await run(controller.signal)
  } finally {
    clearTimeout(timer)
    parent?.removeEventListener('abort', cancel)
  }
}

export async function retryBusyTeaching(request, signal, {
  readOnly = false, withinMs, responseMs, waitForInFlightResponse = false, onWait, isCurrent,
} = {}) {
  const hasDeadline = Number.isFinite(withinMs)
  const deadline = hasDeadline ? performance.now() + Math.max(0, withinMs) : Infinity
  for (let attempt = 0; ; attempt++) {
    try {
      signal?.throwIfAborted()
      if (!Number.isFinite(responseMs)) return await request(signal)
      const remaining = Math.ceil(deadline - performance.now())
      if (remaining <= 0) throw deadlineError()
      return await withCheckInDeadline(request, signal, waitForInFlightResponse ? responseMs : Math.min(responseMs, remaining))
    } catch (failure) {
      const status = failure.response?.status
      const gatewayInterrupted = status === 502 || status === 504
      const connectionInterrupted = !failure.response &&
        (failure.name === 'TimeoutError' || CONNECTION_ERRORS.has(failure.code))
      const retryRead = hasDeadline && readOnly && (gatewayInterrupted || connectionInterrupted)
      const seconds = retryRead ? 1 : Number(failure.response?.headers?.['retry-after'])
      const canRetry = isTeachingAdmissionRejection(failure) || (readOnly && (retryRead || status === 503 || status === 429))
      if (signal?.aborted || !canRetry || !(seconds > 0 && seconds <= 3)
          || (!hasDeadline && attempt >= 2)) throw failure

      // Spread later classroom retries after the usual short recovery has been exhausted.
      const spread = hasDeadline && attempt >= 2 ? 1800 : 800
      const minimumDelay = seconds * 1000
      const jitterWindow = deadline - performance.now() - minimumDelay
      if (jitterWindow <= 0 || isCurrent?.() === false) throw failure
      const delay = minimumDelay + Math.random() * Math.min(spread, jitterWindow)
      onWait?.()
      await waitForTeachingRetry(delay, signal)
      if (performance.now() >= deadline || isCurrent?.() === false) throw failure
    }
  }
}

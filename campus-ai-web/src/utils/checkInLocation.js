// Matches the range for new rounds in ClassCheckInService.
export const CHECK_IN_RADIUS_METERS = 20
const POSITION_REFINEMENT_MS = 2500
const SUBMISSION_MARGIN_MS = 1000
const LOCATION_RETRY_DELAYS_MS = [1000, 2000, 4000]
// Allow for browser time coarsening when comparing acquisition timestamps.
const TIMESTAMP_TOLERANCE_MS = 250

export function readCheckInPosition(geolocation, signal, {
  waitMs, onLowAccuracy, onRetry, maxAccuracyMeters, radiusMeters = CHECK_IN_RADIUS_METERS,
}) {
  const limit = Number.isFinite(maxAccuracyMeters) && maxAccuracyMeters > 0
    ? maxAccuracyMeters
    : radiusMeters
  const preferredAccuracy = radiusMeters * 0.3
  return new Promise((resolve, reject) => {
    if (signal.aborted) {
      reject(signal.reason)
      return
    }
    let watchId
    let finished = false
    let lowAccuracy = false
    let bestPosition
    let lastFailure
    let refinementTimer
    let retryTimer
    let retries = 0
    let watchVersion = 0
    const deadline = performance.now() + waitMs
    const refineBy = deadline - SUBMISSION_MARGIN_MS
    const stopWatch = () => {
      if (watchId === undefined) return
      const stopped = watchId
      watchId = undefined
      geolocation.clearWatch(stopped)
    }
    const cancelRetry = () => {
      clearTimeout(retryTimer)
      retryTimer = undefined
    }
    const finish = (settle, value) => {
      if (finished) return
      finished = true
      clearTimeout(timer)
      clearTimeout(refinementTimer)
      cancelRetry()
      signal.removeEventListener('abort', cancel)
      stopWatch()
      bestPosition = undefined
      settle(value)
    }
    const cancel = () => finish(reject, signal.reason)
    const expire = () => finish(reject, lowAccuracy
      ? new DOMException('位置精度不足', 'AccuracyError')
      : lastFailure ?? new DOMException('定位等待超时', 'TimeoutError'))
    // The browser's position timeout excludes time spent waiting for permission.
    const timer = setTimeout(expire, waitMs)
    signal.addEventListener('abort', cancel, { once: true })

    function watch() {
      if (finished || performance.now() >= deadline) return
      const version = ++watchVersion
      stopWatch()
      const startedAt = Date.now()
      const current = () => !finished && version === watchVersion && performance.now() < deadline
      try {
        const id = geolocation.watchPosition(receivePosition, receiveError, {
          enableHighAccuracy: true, timeout: 12_000, maximumAge: 0,
        })
        if (finished) geolocation.clearWatch(id)
        else watchId = id
      } catch (failure) {
        finish(reject, failure)
      }

      function receivePosition({ coords, timestamp }) {
        if (!current()) return
        const { latitude, longitude, accuracy } = coords ?? {}
        if (!Number.isFinite(latitude) || Math.abs(latitude) > 90 || !Number.isFinite(longitude)
            || Math.abs(longitude) > 180 || !Number.isFinite(accuracy) || accuracy <= 0) return
        if (!Number.isFinite(timestamp) || timestamp < startedAt - TIMESTAMP_TOLERANCE_MS
            || timestamp > Date.now() + TIMESTAMP_TOLERANCE_MS) {
          lastFailure ??= new DOMException('未取得本次定位', 'FreshPositionError')
          scheduleRetry()
          return
        }
        cancelRetry()
        lastFailure = undefined
        const usable = accuracy < radiusMeters && accuracy <= limit
        if (usable && accuracy <= preferredAccuracy) {
          finish(resolve, { latitude, longitude, accuracy })
          return
        }
        if (!lowAccuracy) {
          lowAccuracy = true
          onLowAccuracy?.()
        }
        if (!usable || finished) return
        if (!bestPosition || accuracy < bestPosition.accuracy) {
          bestPosition = { latitude, longitude, accuracy }
        }
        if (refinementTimer !== undefined) return
        // Give a coarse first fix a short chance to improve while leaving time to submit.
        const waitForBetter = Math.min(POSITION_REFINEMENT_MS, refineBy - performance.now())
        if (waitForBetter > 0) {
          refinementTimer = setTimeout(() => {
            if (performance.now() >= deadline) expire()
            else finish(resolve, bestPosition)
          }, waitForBetter)
        } else {
          finish(resolve, bestPosition)
        }
      }

      function receiveError(failure) {
        if (!current()) return
        if (failure.code !== 2 && failure.code !== 3) {
          finish(reject, failure)
          return
        }
        lastFailure = failure
        scheduleRetry()
      }

      function scheduleRetry() {
        const delay = LOCATION_RETRY_DELAYS_MS[retries]
        if (bestPosition || retryTimer !== undefined || delay === undefined || performance.now() + delay >= refineBy) return
        // A watch can wait for movement after an acquisition error. Give it a
        // chance to recover first, then actively request another fresh fix.
        retryTimer = setTimeout(() => {
          retryTimer = undefined
          retries++
          watch()
        }, delay)
        onRetry?.()
      }
    }

    watch()
  })
}

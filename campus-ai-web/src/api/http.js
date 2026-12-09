import { createSessionClient } from './sessionClient.js'
import { createAuthLock } from './authLock.js'
import { createSessionSync } from './sessionSync.js'
import { nextTick, ref } from 'vue'
import { sessionDraftRecovery } from '../utils/sessionDraftRecovery.js'
import { sessionReauthenticationQuery } from '../utils/checkInLink.js'
import { clearCheckInReadback, prepareCheckInReauthentication } from '../utils/checkInReadback.js'

// Older releases persisted tokens. Refresh cookies now restore sessions.
try { localStorage.removeItem('token'); localStorage.removeItem('user') } catch { /* Storage may be unavailable. */ }
try { sessionStorage.removeItem('adminToken'); sessionStorage.removeItem('adminUser') } catch { /* No persistent fallback. */ }

export const withUserAuthLock = createAuthLock(navigator.locks)
export const userSessionEnded = ref(false)
// Public lifecycle counter only, never an access token. Renewal keeps the epoch.
export const userSessionGeneration = ref(0)
const publicRoutes = new Set([
  '/', '/login', '/register', '/forgot-password', '/reset-password',
  '/verify-email', '/privacy', '/teacher-activation', '/connection-error',
])
let sync
const session = createSessionClient({
  baseURL: import.meta.env.VITE_API_BASE_URL,
  withAuthLock: withUserAuthLock,
  checkExternal: () => sync?.check(),
  onExpired: (reason, principal) => {
    const destinationQuery = sessionReauthenticationQuery(window.location)
    const studentCheckIn = destinationQuery.checkIn === 'night' ||
      (destinationQuery.checkIn === '1' && !new URLSearchParams(window.location.search).has('lesson'))
    if (reason === 'expired' && studentCheckIn) prepareCheckInReauthentication(principal)
    else clearCheckInReadback()
    userSessionGeneration.value++
    const destination = '/login?' + new URLSearchParams(destinationQuery)
    sessionDraftRecovery.suspend()
    userSessionEnded.value = true
    // Remove private views and their unload guards before attempting navigation.
    void nextTick(() => {
      if (!publicRoutes.has(window.location.pathname)) window.location.replace(destination)
    })
  },
})
let sharedStorage, channel
try { sharedStorage = window.localStorage } catch { /* Restricted browser storage. */ }
try { channel = new BroadcastChannel('campthink-session-v1') } catch { /* Storage events can still synchronize. */ }
sync = createSessionSync({storage:sharedStorage, events:window, channel, changed:() => {
  clearCheckInReadback()
  sessionDraftRecovery.reset()
  session.expire()
}})
if (import.meta.hot) import.meta.hot.dispose(() => sync.close())
export const publishUserSessionChange = () => sync.publish()
export const adminHttp = session.http
export const getUserAccessToken = session.getToken
export const setUserAccessToken = (token, user) => {
  session.setToken(token, user)
  userSessionGeneration.value++
  if (token) userSessionEnded.value = false
}
export const refreshUserAccess = session.refreshAccess
export const expireUserSession = session.expire
export const requestWithUserSession = session.requestWithSession
export { isSessionExpired, isSessionStale } from './sessionClient.js'
export default session.http

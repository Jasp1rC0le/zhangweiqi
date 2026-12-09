import { computed, ref, watch } from 'vue'
import { defineStore } from 'pinia'
import http, { getUserAccessToken, setUserAccessToken, withUserAuthLock, publishUserSessionChange, userSessionEnded, userSessionGeneration } from '@/api/http'
import { PRIVACY_POLICY_VERSION } from '@/utils/privacyPolicy'
import { sessionDraftRecovery } from '@/utils/sessionDraftRecovery.js'
import { chatReplyCheckpoint } from '@/utils/chatReplyCheckpoint.js'
import {staffTemporarySetup} from '@/utils/staffTemporaryLogin'
import { clearCheckInReadback, restoreCheckInReadback, takeCheckInReauthentication } from '@/utils/checkInReadback.js'

export const useAuthStore = defineStore('auth', () => {
  const token = ref(getUserAccessToken())
  const user = ref(null)
  watch(userSessionEnded, ended => {
    if (ended) { chatReplyCheckpoint.clear(); token.value = ''; user.value = null }
  }, {flush:'sync'})

  const isLoggedIn = computed(() => Boolean(token.value))

  async function login(username, password, identifierType = 'USERNAME', { recoverCheckIn = false } = {}) {
    return withUserAuthLock(async () => {
      const response = await http.post('/api/auth/login', { username, password, ...(identifierType === 'USERNAME' ? {} : { identifierType }) })
      const setup=staffTemporarySetup(response,username)
      if(setup){clearLocalSession();return{...setup,sessionGeneration:userSessionGeneration.value}}
      if (typeof response.data?.token !== 'string' || !response.data.token) {
        throw new Error('登录响应异常，请稍后重试')
      }
      const pending = recoverCheckIn ? takeCheckInReauthentication(response.data.user) : null
      if (!recoverCheckIn) clearCheckInReadback()
      chatReplyCheckpoint.clear()
      setUserAccessToken(response.data.token, response.data.user)
      token.value = response.data.token
      user.value = response.data.user
      sessionDraftRecovery.bind(response.data.user)
      publishUserSessionChange()
      restoreCheckInReadback(user.value, pending)
      sessionDraftRecovery.rebindRevision()
      return { teachingAccess: response.data.teachingAccess }
    })
  }

  async function register(account, academic, recoveryEmail) {
    const response = await http.post('/api/users/registration', {
      account: { ...account, policyVersion: PRIVACY_POLICY_VERSION },
      academic,
      recoveryEmail,
    }, { timeout: 45_000 })

    return response.data
  }

  async function loadCurrentUser() {
    const response = await http.get('/api/auth/me')

    token.value = getUserAccessToken()
    user.value = response.data
    sessionDraftRecovery.bind(response.data)
    return user.value
  }

  function clearLocalSession() {
    clearCheckInReadback()
    chatReplyCheckpoint.clear()
    sessionDraftRecovery.reset()
    token.value = ''
    user.value = null
    setUserAccessToken('')
    userSessionEnded.value = true
    publishUserSessionChange()
  }

  async function logout() {
    return withUserAuthLock(async () => {
      await http.post('/api/auth/logout')
      clearLocalSession()
    })
  }

  return {
    token,
    user,
    isLoggedIn,
    login,
    register,
    loadCurrentUser,
    logout,
    clearLocalSession,
  }
})

import { validActivationExpiry } from './activationExpiry.js'
// A password-setup response must never become an authenticated application session.
export function staffTemporarySetup(response,username){
 if(response?.data?.requiresPasswordSetup!==true)return null
 const data=response.data,ttl=Date.parse(data.expiresAt)-Date.parse(data.serverNow)
 if(response.status!==202||data.username!==username||!Number.isFinite(ttl)||!validActivationExpiry(data.expiresAt,data.serverNow)||data.token||data.user)throw Error('首次设密响应异常，请重新登录')
 return{requiresPasswordSetup:true,username:data.username,expiresAt:data.expiresAt}
}
export function staffSetupDestination(code){
 if(!/^[A-Za-z0-9_-]{43}$/.test(code||''))throw Error('临时口令无效，请重新登录')
 return'/teacher-activation#code='+code
}

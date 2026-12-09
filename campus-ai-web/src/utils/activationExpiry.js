// Server time is authoritative. Issued links expire at the next Beijing midnight.
export function validActivationExpiry(expiresAt, serverNow) {
  const expiry=Date.parse(expiresAt), now=Date.parse(serverNow)
  if(!Number.isFinite(expiry)||!Number.isFinite(now)||expiry<=now)return false
  const beijingOffset=8*60*60*1000, day=24*60*60*1000
  const midnight=(Math.floor((now+beijingOffset)/day)+1)*day-beijingOffset
  // Accept unexpired legacy short links during a rolling deployment.
  return expiry<=midnight
}

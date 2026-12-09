import http from './http'
import { postLeaveApplication } from './leaveAttachments'
const base='/api/teaching/leave-applications'
export const previewDayLeave=(from,to,signal)=>http.get(`${base}/preview`,{params:{from,to},signal})
export const submitDayLeave=(input,signal)=>postLeaveApplication(base,input,signal)
export const readDayLeave=(id,view,signal)=>http.get(`${base}/${encodeURIComponent(id)}`,{params:{view},signal})
export const readDayLeaves=(view,state,page,signal)=>http.get(base,{params:{view,state,page},signal})
export const reviewDayLeave=(id,input,signal)=>http.post(`${base}/${encodeURIComponent(id)}/review`,input,{signal})
export const withdrawDayLeave=(id,signal)=>http.post(`${base}/${encodeURIComponent(id)}/withdraw`,{}, {signal})
export const cancelDayLeave=(id,input,signal)=>http.post(`${base}/${encodeURIComponent(id)}/cancel`,input,{signal})

// Academic matching data stays out of public usernames and display nicknames.
export function studentRegistrationAccount(form,uuid=()=>crypto.randomUUID()){
 const number=String(form.studentNumber||'').trim(),name=String(form.studentName||'').trim()
 const control=Array.from(number+name).some(character=>{const code=character.codePointAt(0);return code<32||code>=127&&code<=159})
 if(!number||number.length>40||!name||name.length>100||control)throw Error('请填写本人学号和姓名')
 const username=form.studentAlias||'student_'+uuid().replaceAll('-','')
 if(!/^student_[a-f0-9]{32}$/.test(username))throw Error('注册状态已变化，请重新选择学号注册')
 return{username,nickname:'同学',studentIdentity:{studentNumber:number,studentName:name}}
}
export function studentRegistrationOutcomeUncertain(error){
 const status=error?.response?.status
 if(status===503&&error.response?.data?.message?.includes('本次未创建账号'))return false
 return !status||status>=500
}

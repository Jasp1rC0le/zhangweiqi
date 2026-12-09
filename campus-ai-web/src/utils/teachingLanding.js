// Login remains ordinary authenticated login. Only server-confirmed teaching views select a default page.
export async function teachingLanding({destination='/chat',user,readAccess}){
 if(destination!=='/chat')return destination
 if(user?.role==='ADMIN')return '/zhongde-admin'
 try{
  const access=await readAccess()
  if(access?.enabled!==true||!Array.isArray(access.views))return destination
  if(access.views.includes('TEACHER'))return '/zhongde-attendance?tool=roll-call&view=TEACHER'
  for(const view of ['SECRETARY','COUNSELOR','STUDENT'])if(access.views.includes(view))return '/zhongde-attendance?view='+view
 }catch{/* Failure to choose a teaching home must not invalidate a successful login. */}
 return destination
}

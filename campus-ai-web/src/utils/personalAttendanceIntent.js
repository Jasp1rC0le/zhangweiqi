import { calendarRangeForText } from './scheduleIntent.js'
// Reads only the signed-in student's records. Mutations and third-party queries keep their existing workflow.
export function personalAttendanceIntent(value,{today}={}) {
 if(typeof value!=='string'||value.length>300)return null
 const text=value.normalize('NFKC').trim()
 if(!/考勤|出勤|缺勤|旷课|迟到|早退|请假/.test(text))return null
 if(/修改|改为|改成|记录|登记|标记|审批|审核|批准|申请请假|我要请假|帮我请假|导出|下载|删除|清空|制度|规定|政策|怎么|如何|代码|接口/.test(text.replace(/考勤记录|出勤记录|请假记录/g,'')))return null
 if(/同学|他|她|全班|我们班|全校|学生|老师|教师|导员|辅导员|学院|班级|别人|某人|\d{8,}/.test(text))return null
 if(/请假/.test(text)&&!/情况|记录|多少|几|查|看|统计/.test(text))return null
 const remainder=text.replace(/(?:20\d{2}[-年/.])?\d{1,2}[-月/.]\d{1,2}日?/g,'').replace(/(?:最近|过去|近)[\d一二两三四五六七八九十]+(?:个)?(?:天|日|周|星期)/g,'').replace(/(?:本|这|上|下)(?:个)?(?:周|星期|礼拜|月)|今天|昨天|前天|明天/g,'').replace(/考勤记录|出勤记录|请假记录|考勤|出勤|缺勤|旷课|迟到|早退|请假|情况|记录|有没有|查询|查看|统计|多少|几次|几节|怎么样|如何|一下|帮忙|麻烦|本人|自己|想要|想|需要|看|查|请|帮|我|的|了|过|是|吗|呢|吧|有|没|总共|共|次|节|最近|[？?。!！,，\s]/g,'')
 if(remainder&&!/学期|学年|全年|整年/.test(remainder))return null
 if(!/我(?:自己)?的|本人|我.*(?:考勤|缺勤|旷课|迟到|早退|请假|出勤)|^(?:查|查一下|查询|查看)?(?:考勤|出勤)(?:情况|记录)?[?？。]*$/.test(text))return null
 const range=calendarRangeForText(text,{today,maxDays:31})
 return {from:range.from,to:range.to,clarification:range.clarification||'',defaultRange:!range.explicit}
}

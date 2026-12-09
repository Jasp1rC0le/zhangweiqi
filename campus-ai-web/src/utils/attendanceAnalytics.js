export function sourceText(value,fallback='待确认'){
 if(value===null||value===undefined)return fallback
 const text=String(value).trim()
 return !text||/^(?:#?N\/A|NaN)$/i.test(text)?fallback:text
}
export function absenceRateLabel(value){
 if(value===null||value===undefined)return '—'
 if(typeof value!=='number'||!Number.isFinite(value)||value<0||value>100)return '待核验'
 return value.toFixed(1)+'%'
}
export function metricState(row){
 if(!row||!Number.isFinite(Number(row.expected))||!Number.isFinite(Number(row.marked)))return '统计待核验'
 if(Number(row.expected)===0)return '无课次数据'
 if(Number(row.marked)===0)return '尚未点名'
 return row.absence_rate===null?'统计待核验':absenceRateLabel(row.absence_rate)
}
export function validateMetrics(row){
 if(!row||['expected','marked','unmarked','absent','on_time','late','excused','early_leave'].some(k=>typeof row[k]!=='number'||!Number.isSafeInteger(row[k])||row[k]<0))throw new Error('统计数据不完整')
 if(row.expected!==row.marked+row.unmarked||row.marked!==row.on_time+row.late+row.absent+row.excused+row.early_leave)throw new Error('统计人数不一致')
 if(row.absence_rate!==null&&(typeof row.absence_rate!=='number'||!Number.isFinite(row.absence_rate)||row.absence_rate<0||row.absence_rate>100))throw new Error('统计比率无效')
 if(row.marked===0&&row.absence_rate!==null)throw new Error('未点名不能产生缺勤率')
 return row
}

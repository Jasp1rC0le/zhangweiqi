import {validateMetrics} from './attendanceAnalytics.js'

/** Separate segments preserve days without a denominator; they are not a zero-rate line. */
export function absenceTrendGeometry(days){
  if(!Array.isArray(days)||days.length>54)throw new Error('统计趋势范围异常')
  const points=days.map((day,index)=>{
    validateMetrics(day)
    if(!/^\d{4}-\d{2}-\d{2}$/.test(day.day))throw new Error('统计日期异常')
    return {day:day.day,rate:day.absence_rate,x:days.length===1?280:24+index*512/(days.length-1),y:day.absence_rate===null?null:152-day.absence_rate*1.28}
  })
  const segments=[];let segment=[]
  for(const point of points){if(point.y===null){if(segment.length)segments.push(segment);segment=[]}else segment.push(point)}
  if(segment.length)segments.push(segment)
  const interval=Math.max(1,Math.ceil((days.length-1)/4))
  return {points,segments:segments.map(segment=>segment.map(p=>`${p.x.toFixed(2)},${p.y.toFixed(2)}`).join(' ')),labels:points.filter((_,i)=>i===0||i===points.length-1||i%interval===0),hasData:points.some(p=>p.y!==null)}
}
export function attendanceDistribution(row){
  validateMetrics(row)
  return [
    {key:'on_time',label:'按时',tone:'present'},
    {key:'absent',label:'缺勤',tone:'absent'},
    {key:'late',label:'迟到',tone:'late'},
    {key:'early_leave',label:'早退',tone:'late'},
    {key:'excused',label:'请假',tone:'excused'},
    {key:'unmarked',label:'待点名',tone:'unknown'},
  ].map(item=>({...item,count:row[item.key],percent:row.expected?row[item.key]*100/row.expected:0}))
}

const RATE_STEPS=[1,2,3,5,8,10,15,20,30,40,50,60,80,100]
/** Smallest readable percentage ceiling, so 3% and 6% do not both look flat on a 0–100% axis. */
export function rateScale(values){
  const top=Math.max(0,...values.filter(value=>typeof value==='number'&&Number.isFinite(value)))
  return RATE_STEPS.find(step=>step>=top)??100
}
/** Column geometry for period absence rates. Periods without marked records stay empty, never zero. */
export function absenceRateColumns(days,{width=560,height=200,left=40,right=8,top=14,bottom=30}={}){
  if(!Array.isArray(days)||days.length>54)throw new Error('统计趋势范围异常')
  for(const day of days){validateMetrics(day);if(!/^\d{4}-\d{2}-\d{2}$/.test(day.day))throw new Error('统计日期异常')}
  const max=rateScale(days.map(day=>day.absence_rate))
  const plotWidth=width-left-right,plotHeight=height-top-bottom,slot=plotWidth/Math.max(1,days.length)
  const bar=Math.max(3,Math.min(36,slot*.62)),baseline=top+plotHeight
  const columns=days.map((day,index)=>{
    const rate=day.absence_rate,size=rate===null?0:Math.max(rate>0?2:0,rate/max*plotHeight)
    return {day:day.day,to:day.to||day.day,rate,absent:day.absent,marked:day.marked,
      x:left+index*slot+(slot-bar)/2,width:bar,y:baseline-size,height:size,center:left+index*slot+slot/2}
  })
  const last=columns.length-1,interval=Math.max(1,Math.ceil(columns.length/7))
  const labels=columns.filter((_,index)=>index===last||index%interval===0&&last-index>=interval)
  return {max,baseline,left,right:width-right,columns,labels,hasData:columns.some(column=>column.rate!==null),
    ticks:[0,max/2,max].map(value=>({value,y:baseline-value/max*plotHeight}))}
}

const semesterPattern = /(?<first>20\d{2})\s*[-—–至/]\s*(?<second>20\d{2})(?:\s*学年)?\s*(?:[-—–]\s*)?(?:第\s*)?(?<half>[一二12])\s*(?:学期)?/
const yearPattern = /(20\d{2})\s*[-—–至/]\s*(20\d{2})(?:\s*学年)?/
const relativePeriod = /(?:本|这(?:一|个)?|当前|上(?:一|个)?|下(?:一|个)?)(?:学期|学年)/
const requestedPeriod = new RegExp(`${semesterPattern.source}|${yearPattern.source}|${relativePeriod.source}|累计|全部学期|所有学期`, 'g')
const otherTime = /(?:过去|最近|上|下)(?:[一二两三四五六七八九十\d]+)?个?(?:月|天|年|周)|今年|去年|前年|明年|[上下]半年|半(?:个)?学期|大[一二三四五](?:上|下)?|20\d{2}\s*(?:年|学年)|20\d{2}-\d{1,2}-\d{1,2}|第\s*[一二三四五\d]+\s*学期/
const quotedCourse = /《[^》]+》|“[^”]+”|「[^」]+」|"[^"]+"/g
const ownSubject = /^(?:我(?:自己)?的?|本人的?|自己的)\s*/
const topicSwitch = /^(?:那|再(?:查|看)?|换(?:成)?)\s*/
const readPrefix = /^(?:(?:请问|能不能|能否|麻烦你?|帮我|给我|请|查一下|查一查|查查|查下|查看|查询|查|看一下|看看|看)\s*)+/
const gradeEnding = /^(?<subject>.+?)(?<metric>(?:(?:期中(?:考试)?|期末(?:考试)?)(?:卷面)?|平时|卷面|补考|总评|课程)?(?:分数|成绩)|(?:(?:期中|期末)(?:考试)?卷面|平时|卷面|补考|总评)分)(?:(?:是|有)?(?:多少(?:分)?|几分))?(?:呢|吗|呀|啊|来着)?$/
const reportedScore = /^(?<subject>.+?)(?<metric>期末考试|期中考试|补考)?(?:考[了得]|得了|拿了)(?:多少分?|几分)(?:呢|吗|呀|啊|来着)?$/
const separateScore = /^(?:期中(?:考试)?(?:卷面)?|期末(?:考试(?:卷面)?|卷面)|平时|卷面|补考)(?:成绩|分数|分)?$/

export function academicSemesterKey(value) {
  if (typeof value !== 'string') return ''
  const text = value.normalize('NFKC').trim()
  const match = semesterPattern.exec(text)
  if (!match || match[0] !== text) return ''
  const { first, second, half } = match.groups
  if (Number(second) !== Number(first) + 1) return ''
  return `${first}-${second}-${half === '一' || half === '1' ? 1 : 2}`
}

export function academicPeriodKey(value) {
  const term = academicSemesterKey(value)
  if (term || typeof value !== 'string') return term
  const text = value.normalize('NFKC').trim()
  const year = yearPattern.exec(text)
  return year && year[0] === text && Number(year[2]) === Number(year[1]) + 1 ? `${year[1]}-${year[2]}` : ''
}

function requestedPeriodKey(value) {
  if (/^(?:累计|全部学期|所有学期)$/.test(value)) return 'ALL'
  if (relativePeriod.test(value)) {
    const direction = value.startsWith('上') ? 'PREVIOUS' : value.startsWith('下') ? 'NEXT' : 'CURRENT'
    return value.endsWith('学年') ? `${direction}_YEAR` : direction
  }
  return academicPeriodKey(value) || 'UNRESOLVED'
}

export function academicPeriodRequest(value) {
  const terms = []
  const rest = value.replace(requestedPeriod, part => {
    terms.push(requestedPeriodKey(part))
    return ' '
  }).trim()
  if (otherTime.test(rest)) return { terms: ['UNRESOLVED'], rest: rest.replace(otherTime, '').trim() }
  return { terms: [...new Set(terms)], rest }
}

export const usesCurrentAcademicTerm = value => /^(?:CURRENT|PREVIOUS|NEXT)(?:_YEAR)?$/.test(value)

export function academicGradeTerm(request, current) {
  if (!usesCurrentAcademicTerm(request)) return academicPeriodKey(request)
  const key = academicSemesterKey(current)
  if (!key || request === 'CURRENT') return key
  const [first, , half] = key.split('-').map(Number)
  if (request.endsWith('_YEAR')) {
    const start = first + (request === 'PREVIOUS_YEAR' ? -1 : request === 'NEXT_YEAR' ? 1 : 0)
    return `${start}-${start + 1}`
  }
  const index = first * 2 + half - 1 + (request === 'PREVIOUS' ? -1 : 1)
  const year = Math.floor(index / 2)
  return `${year}-${year + 1}-${index % 2 + 1}`
}

export function academicPeriodRows(records, period) {
  if (!period) return records
  const key = academicPeriodKey(period)
  return records.filter(row => {
    const term = academicPeriodKey(row.semester)
    return key ? term === key || term.startsWith(`${key}-`) : row.semester === period
  })
}

export function academicPeriodLabel(period) {
  const key = academicPeriodKey(period)
  if (!key) return period
  const [first, second, half] = key.split('-')
  return `${first}—${second}学年${half ? `第${half === '1' ? '一' : '二'}学期` : ''}`
}

function cutTerm(value) {
  const unquoted = value.replace(quotedCourse, part => ' '.repeat(part.length))
  const match = unquoted.matchAll(requestedPeriod).next().value
  if (!match) return { subject: value, term: '' }
  const term = requestedPeriodKey(match[0])
  const before = value.slice(0, match.index).trim()
  const after = value.slice(match.index + match[0].length).trim().replace(/^的/, '').trim()
  return { subject: [before, after].filter(Boolean).join(' '), term }
}

function courseName(value) {
  const text = value.trim().replace(/的$/, '').trim()
  if (/^(?:(?:这|那)(?:一)?(?:门课?|科)|该课程?)$/.test(text)) return ''
  const quoted = text.match(/^(?:《(.+)》|“(.+)”|「(.+)」|"(.+)")$/)
  const name = quoted ? quoted.slice(1).find(Boolean).trim() : text
  if (!quoted && /的|同学|室友|舍友|同桌|朋友|同事|学生|老师|教师|组员|全班|班里|他们|她们|我们|别人|他人|年级|平均|排名|汇总|整体|全部|学号|证件号|复核|公布|时间|成绩|分数|什么时候|在哪里/.test(name)) return null
  if (/^(?:这门|那门|课|课程|个人|我|本人|自己|期末|期中|平时|卷面|总评|补考)$/.test(name)) return null
  return /^[\p{L}\p{N} ._·＋+#&()（）/-]{2,60}$/u.test(name) ? name : null
}

export function ownCourseGradeSubject(value) {
  const { subject, term } = cutTerm(value)
  if (!ownSubject.test(subject)) return null
  const course = courseName(subject.replace(ownSubject, ''))
  return course === null ? null : { course, term }
}

export function resolveCourseGradeIntent(text, previous) {
  const clauses = text.trim().split(/[，,。！？!?；;\n]/)
  const first = clauses.find(Boolean)
  if (!first || first.length > 125) return null
  const continuing = previous?.kind === 'COURSE_GRADES' && topicSwitch.test(first)
  const clause = continuing ? first.replace(topicSwitch, '') : first
  const question = clause.replace(readPrefix, '').trim()
  const score = reportedScore.exec(question) || gradeEnding.exec(question)
  if (score) {
    const { subject, term } = cutTerm(score.groups.subject)
    const own = ownCourseGradeSubject(score.groups.subject)
    const directCourse = question !== clause && (!subject.trim().endsWith('的') || /^[《“「"]/.test(subject))
    const course = own ? own.course : (continuing || directCourse) && !ownSubject.test(subject) ? courseName(subject) : null
    if (course !== null) return {
      kind: 'COURSE_GRADES', course, term: term || (continuing ? previous.term : ''),
      component: separateScore.test(score.groups.metric || ''),
    }
  }
  if (!continuing) return null
  const { subject, term } = cutTerm(question.replace(/的?(?:呢|吗|呀|啊)$/, '').trim())
  if (term && !subject.trim()) return { ...previous, term }
  if (separateScore.test(subject)) return { ...previous, term: term || previous.term, component: true }
  const named = /^[《“「"]/.test(subject) ? courseName(subject) : null
  if (named) return { kind: 'COURSE_GRADES', course: named, term: term || previous.term, component: false }
  return null
}

const courseKey = value => value.normalize('NFKC').toLowerCase().replace(/[\s._·()\-—–/]/g, '')

function hasShortName(name, term) {
  const full = [...courseKey(name)]
  const [first, ...rest] = term
  if (full[0] !== first) return false
  // Keep the first character and allow up to five omitted characters between matches.
  let position = 0
  for (const character of rest) {
    const next = full.indexOf(character, position + 1)
    if (next < 0 || next - position > 6) return false
    position = next
  }
  return true
}

export function findAcademicCourseGrades(records, query) {
  const key = courseKey(query)
  if (!key) return { rows: [], abbreviated: false }
  const exact = records.filter(row => courseKey(row.name) === key || courseKey(row.code) === key)
  if (exact.length) return { rows: exact, abbreviated: false }
  if (key.length < 2) return { rows: [], abbreviated: false }
  const partial = records.filter(row => courseKey(row.name).includes(key))
  if (partial.length) return { rows: partial, abbreviated: false }
  if (!/^\p{Script=Han}{2,6}$/u.test(key)) return { rows: [], abbreviated: false }
  return { rows: records.filter(row => hasShortName(row.name, key)), abbreviated: true }
}

import { academicPeriodKey, academicPeriodRequest, ownCourseGradeSubject, resolveCourseGradeIntent } from './academicGradeLookup.js'

// Explicit owner-selected grade source, deterministic arithmetic, never a grade conversion rule.
export const ACADEMIC_TEMPLATE =
  '学期,课程代码,课程名称,学分,成绩,绩点,计入GPA\n示例学期,DEMO101,合成课程,2,85,3.5,是\n'
function csv(text) {
  if (typeof text !== 'string' || text.length > 100000)
    throw new Error('成绩文字限10万字符，请拆分。')
  const rows = []
  let row = [],
    cell = '',
    quoted = false,
    closed = false
  for (let i = 0; i <= text.length; i++) {
    const c = i === text.length ? '\n' : text[i]
    if (quoted) {
      if (c === '"') {
        if (text[i + 1] === '"') {
          cell += '"'
          i++
        } else {
          quoted = false
          closed = true
        }
      } else {
        if (i === text.length) throw new Error('CSV引号未闭合')
        cell += c
      }
      continue
    }
    if (c === '"') {
      if (cell || closed) throw new Error('CSV引号位置错误')
      quoted = true
      continue
    }
    if (c === ',' || c === '\n' || c === '\r') {
      row.push(cell.trim())
      cell = ''
      closed = false
      if (c !== ',') {
        if (row.some(Boolean)) rows.push(row)
        row = []
        if (c === '\r' && text[i + 1] === '\n') i++
      }
      continue
    }
    if (closed && !/\s/.test(c)) throw new Error('引号字段后出现多余内容')
    cell += c
  }
  return rows
}
export function parseAcademicRecords(text) {
  const rows = csv(text.replace(/^\uFEFF/, '')),
    headers = rows.shift()
  const required = ['学期', '课程代码', '课程名称', '学分', '成绩', '绩点', '计入GPA']
  if (
    !headers ||
    headers.length !== 7 ||
    new Set(headers).size !== 7 ||
    required.some((h) => !headers.includes(h))
  )
    throw new Error(
      '请按模板提供学期、课程代码、课程名称、学分、成绩、绩点、计入GPA七列。不会猜测分数到绩点的换算规则。',
    )
  if (!rows.length || rows.length > 200) throw new Error('一次提供1至200条本人成绩记录。')
  const seen = new Set()
  return rows.map((values, index) => {
    if (values.length !== 7) throw new Error(`第${index + 2}行不是7列。`)
    const r = Object.fromEntries(headers.map((h, i) => [h, values[i]])),
      key = `${academicPeriodKey(r.学期) || r.学期}\0${r.课程代码}`
    if (
      !r.学期 ||
      !r.课程代码 ||
      !r.课程名称 ||
      !r.成绩 ||
      [r.学期, r.课程代码, r.课程名称, r.成绩].some((v) => v.length > 100) ||
      seen.has(key)
    )
      throw new Error(
        `第${index + 2}行缺少字段或同学期课程代码重复；重修规则须先人工明确，不会自动挑最高分。`,
      )
    seen.add(key)
    if (
      !/^\d{1,3}(?:\.\d{1,2})?$/.test(r.学分) ||
      Number(r.学分) > 100 ||
      !['是', '否'].includes(r.计入GPA) ||
      (r.绩点 && !/^(?:[0-9](?:\.\d{1,3})?|10(?:\.0{1,3})?)$/.test(r.绩点))
    )
      throw new Error(`第${index + 2}行学分、绩点或计入标记无效。`)
    return {
      semester: r.学期,
      code: r.课程代码,
      name: r.课程名称,
      credits: Number(r.学分),
      grade: r.成绩,
      points: r.绩点 === '' ? null : Number(r.绩点),
      included: r.计入GPA === '是',
    }
  })
}
export function academicSummary(records) {
  const included = records.filter((r) => r.included && r.credits > 0),
    credits = included.reduce((n, r) => n + r.credits, 0),
    missing = included.filter((r) => r.points === null).length
  return {
    records: records.length,
    credits: Number(credits.toFixed(2)),
    missing,
    gpa:
      credits > 0 && !missing
        ? Number((included.reduce((n, r) => n + r.credits * r.points, 0) / credits).toFixed(3))
        : null,
  }
}
const academicPolicyTerms = /知识库|政策|制度|流程|规定|规则|公式/
const cetResultExam = /四六级|[四六46]级|(?<![a-z0-9])CET(?:-?SET)?[46]?(?![a-z0-9])/i
const cetResultSubject = /成绩|查分|出分|电子报告单/
const cetResultProcedure = /查分|出分|出成绩|公布|发布|何时|什么时候|啥时候|几号|哪天|几点|多久|入口|在哪|怎么查|怎么下载|怎么打印/
const cetResultFollowUp = /^(?:那(?:么)?|然后|再问下)?(?:这次|本次)?(?:笔试|口试)?(?:成绩|查分|出分|电子成绩报告单|电子成绩单|电子报告单|成绩报告单|成绩单)(?:(?:何时|什么时候|哪天|几号|现在)(?:能|可以)?(?:查|看|下载|出来?|公布|发)?|在哪(?:里|儿)?(?:查|看|下载|打印)?|怎么(?:查|看|下载|打印)|入口|公布|出来?|发布|开放)?(?:了|了吗|吗|呢|么)?$/
const privateCetResults = /计算机|教务系统|学校系统|数据库|课程成绩|总评|绩点|多少分|几分|我的分数|查我的|下载我的|导出我的|调取|读取|别人的|复核|核查|修改|盖章|档案馆|密码|验证码|学号|身份证|\d{8,}/

function isOfficialCetSource(source) {
  const url = source?.url ?? ''
  if (/^https:\/\/cjcx\.neea\.edu\.cn\/(?:xhtml1\/folder\/21033\/653-1|html1\/folder\/21094\/9512-1)\.htm$/.test(url)) return true
  if (/^https:\/\/resource\.neea\.edu\.cn\/project\/CET\/News\/CandidateNotice-CET(?:-SET)?\.pdf(?:\?v=[0-9.]+)?$/.test(url)) return true
  return /^https:\/\/(?:www|cet)\.neea\.edu\.cn\/(?:x?html1)\/report\/\d{4}\/[\d-]+\.htm$/.test(url)
    && cetResultExam.test((source?.title ?? '').replace('四、六级', '四六级'))
}

export function isCetResultGuidance(text, previousSources = []) {
  const question = String(text ?? '').normalize('NFKC').replace(/[\s,，、。!?！？]+/g, '')
  if (question.length > 180 || !cetResultSubject.test(question) || privateCetResults.test(question)) return false
  if (cetResultExam.test(question) && cetResultProcedure.test(question)) return true
  return cetResultFollowUp.test(question) && Array.isArray(previousSources) && previousSources.some(isOfficialCetSource)
}

const academicClauses = /[，,。！？!?；;\n]/
const recordRequest = /^(?:(?:请问|请|帮我|帮忙|麻烦你?|给我|我想要?|我要|我需要|先|再|然后|能不能|能否|另外|顺便)\s*)*(查一下|查一查|查查|查看|查询|查|看一下|看看|看|调取|读取|打开|下载|导出|修改|更改|更正|删除|设为|改成|覆盖|录入|导入)\s*(?!到|出|完|了|过)(.{0,60}?)(?=(?:本次|这次|期末|期中|考试|补考|重考|缓考|重修|平时)?(?:成绩|绩点|GPA|学号))/i
const ownTarget = /^(?:(?:本|这|上|下)(?:个)?学期的?)?(?:我(?:自己)?的?|本人的?|自己的?)?$/
const generalAudience = /^(?:(?:本校|学校|中德|天津中德应用技术大学)的?)?(?:(?:全日制本科|本科|高职|专科|本专科|研究生)(?:学生|生)?的?)?$/
const recordChange = /修改|更改|更正|删除|设为|改[成到为]|改(?:一下|下)?(?=我的|本人的|成绩)|覆盖|录入|导入/
const reviewProcess = /复核|复查|申诉|异议/
const procedureQuestion = /如何|怎么|怎样|哪里|哪儿|去哪|找谁|找哪个|受理|(?:几|多少)(?:个?工作)?天|多久|期限|截止|申请表|什么材料|需要带|有没有|能否|能不能|可以|可不可以/
const reviewStatus = /(?:复核|复查|申诉)(?:申请)?的?(?:进度|结果|状态|记录)/
const exam = /补考|重考|缓考|重修/
const calculation = /计分|记分|折算|换算|计入|算入|(?:怎么|如何|还|也|只|是否)(?:计算|算|记|计)|(?:最后|最终)(?:能)?(?:记|算)多少|(?:成绩|分数)(?:能)?(?:记|算)多少/
const transcript = /成绩单|成绩证明/
const transcriptService = /申请|办理|补办|补领|补开|开具|(?:补|开|办|打)(?:(?:一|两|几)[份张]|个)|盖章|用印|档案馆|档案室/
const transcriptInstructions = /(?:如何|怎么|怎样|哪(?:里|儿|个窗口)).{0,6}(?:开|办|打)(?:成绩[单证]|[？?。！!\s]|$)/
const transcriptAudience = /^(?:(?:本校|学校|中德|天津中德应用技术大学)的?)?(?:(?:毕业生|校友|在校生)的?)?$/
const transcriptFormat = /(?:盖章|纸质|官方)的?$/
const personalAcademicData = /学号|绩点|GPA|(?:成绩|分数)\s*(?:是|有)?\s*(?:多少|几分)|发(?:给)?我|给我看/i
const transcriptTransfer = /上传|保存|下载|导出|发(?:送)?(?:给)?我|读取|调取/
const degreeEligibility = /学位|毕业证|毕业资格|能(?:否|不能)?毕业|结业/
const gradePoint = /绩点|GPA/i
const statedGradePoint = /^(?:如果|假如|假设)?\s*(?:我的?|本人的?)?\s*(?:总?平均(?:学分)?|学分|累计)?(?:绩点|GPA)\s*(?:是|为|只有|[:=])?\s*\d{1,2}(?:\.\d{1,4})?\s*(?:分)?(?=$|能|可以|可不可以|会不会|是否|够不够|影响)/i
const degreeGradeRequirement = /(?:最低|至少|不低于|要求|卡)\s*的?\s*(?:总?平均(?:学分)?|学分|累计)?(?:绩点|GPA)|(?:绩点|GPA)\s*的?\s*(?:最低|门槛|要求|标准|(?:要|得)(?:多少|到|达到))/i
const personalGradeRequirement = /(?:我(?:自己)?的?|本人的?|自己的?)\s*(?:(?:本|这|上|下)(?:个)?学(?:期|年)的?\s*)?(?:总?平均(?:学分)?|学分|累计)?(?:绩点|GPA)/i

function degreePolicyTarget(target) {
  const audience = target.replace(/(?:20\d{2}\s*[年届级]|今年|本届)/g, '')
    .replace(/(?:申请)?(?:学士)?(?:学位(?:证|授予)?|毕业资格|毕业证)(?:的)?(?:最低)?$/, '').trim()
  return degreeEligibility.test(target) && generalAudience.test(audience)
}

function degreeGradeClause(clause) {
  // An additional GPA mention can be a request to read a record without a clause separator.
  return clause.match(/绩点|GPA/gi)?.length === 1 && (statedGradePoint.test(clause)
    || degreeGradeRequirement.test(clause) && !personalGradeRequirement.test(clause))
}

function gradeReleaseProcedure(text) {
  return /成绩|分数|出分/.test(text)
    && /公布|发布|出分|出成绩|(?:查到|看到).{0,4}(?:成绩|分数)|(?:成绩|分数).{0,18}(?:可查|查得?到|出来|出(?=$|[呢呀啊了，,。！？!?；;\s]))/.test(text)
    && /什么时候|啥时候|何时|哪天|哪日|几号|多久|多长时间|(?:几|多少)(?:个?工作)?[天日]|(?:公布|发布)时间|时间表/.test(text)
    && !personalAcademicData.test(text) && !reviewStatus.test(text)
}

function reviewProcedure(text) {
  return reviewProcess.test(text) && procedureQuestion.test(text) && !reviewStatus.test(text)
}

function transcriptProcedure(text) {
  return transcript.test(text) && !recordChange.test(text) && !personalAcademicData.test(text)
    && !/(?:申请|补办|办理)(?:的)?(?:进度|结果|状态|记录)/.test(text)
    && (transcriptService.test(text) || transcriptInstructions.test(text)
      || procedureQuestion.test(text) && /打印|办成绩[单证]/.test(text))
}

function requestsTranscriptFile(clause) {
  return transcript.test(clause) && transcriptTransfer.test(clause)
    && !/怎么|如何|怎样|从哪|在哪|哪儿|去哪|申请下载|下载入口|下载办法/.test(clause)
}

function academicRecordClause(text) {
  for (const part of text.split(academicClauses)) {
    const clause = part.trim()
    const match = recordRequest.exec(clause)
    if (!match) continue
    const [, action, subject] = match
    const target = transcript.test(clause) ? subject.trim().replace(transcriptFormat, '') : subject.trim()
    if (generalAudience.test(target) && (academicPolicyTerms.test(clause)
      || reviewProcedure(clause) || exam.test(clause) && calculation.test(clause))) continue
    if (/^[查看]/.test(action) && gradeReleaseProcedure(clause)
      && (generalAudience.test(target) || ownTarget.test(target) || ownCourseGradeSubject(target))) continue
    // Looking up a procedure for an audience is different from opening a person's record.
    if (/^[查看]/.test(action) && transcriptAudience.test(target) && transcriptProcedure(clause)) continue
    if (/^[查看]/.test(action) && degreePolicyTarget(target) && degreeGradeRequirement.test(clause)) continue
    return { clause, target }
  }
  return null
}

const summaryConnectors = /分别|各自|对比|比较|多少(?:分)?|和|与|及|各|的|呢|\s+/g

function summaryIntent(kind, terms, text) {
  const comparing = /分别|各|对比|比较|和|与/.test(text)
  if (terms.length > 1 && !comparing) terms = terms.filter(term => term !== 'ALL')
  if (!terms.length) return { kind }
  if (terms.length === 1) return { kind, term: terms[0] }
  if (kind === 'GPA' && terms.length === 2 && comparing) return { kind, terms }
  return { kind, term: 'UNRESOLVED' }
}

function summaryFollowup(text, previous) {
  if (!['GPA', 'GRADES'].includes(previous?.kind)) return null
  const probe = text.replace(/^(?:那|再(?:查|看)?|换(?:成)?)/, '').replace(/[。！？!?]+$/, '').trim()
  const { terms, rest } = academicPeriodRequest(probe)
  return terms.length && !rest.replace(summaryConnectors, '') ? summaryIntent(previous.kind, terms, probe) : null
}

export function isAcademicGuidanceQuestion(text) {
  const normalized = text.normalize('NFKC')
  if (degreeEligibility.test(normalized) && !/成绩|学号|证件号/.test(normalized) && !recordChange.test(normalized)) {
    const gradeClauses = normalized.split(academicClauses).map(clause => clause.trim()).filter(clause => gradePoint.test(clause))
    if (gradeClauses.length && gradeClauses.every(degreeGradeClause) && !academicRecordClause(normalized)) return true
  }
  if (transcriptProcedure(text)) {
    const clauses = text.split(academicClauses)
    if (!clauses.some(requestsTranscriptFile)
      && clauses.every(clause => !/成绩|分数/.test(clause) || transcript.test(clause))) return !academicRecordClause(text)
  }
  const asksReviewProcedure = reviewProcedure(text)
  const asksExamCalculation = exam.test(text) && calculation.test(text)
  if (!asksReviewProcedure && !asksExamCalculation && !gradeReleaseProcedure(text)) return false
  if (/学号|成绩单/.test(text) || reviewStatus.test(text)) return false
  return !academicRecordClause(text)
}

export function resolveAcademicIntent(text, previous = null) {
  const original = String(text || '').normalize('NFKC').trim()
  const identity = original.replace(/[\s，,。！!？?]+/g, '')
  if (/^(?:请问|帮我查一下|帮我查|告诉我)?(?:我是谁|你知道我是谁|你知道我叫什么|我叫什么(?:名字)?|我的(?:身份|学籍|账号|用户名|昵称|班级|学院)(?:是什么|是多少)?|我(?:是|在|属于)(?:哪个|什么)(?:班|班级|学院)(?:的)?|我(?:有(?:没有)?|是否|有没有)(?:绑定|关联)学籍)(?:吗|呢)?$/.test(identity)
    || ['IDENTITY','NUMBER'].includes(previous?.kind) && /^(?:那|我的)?(?:昵称|用户名|名字|班级|学院|学籍)(?:呢|是什么)?$/.test(identity)) return { kind: 'IDENTITY' }
  const question = original.replace(/[《“「"][^》”」"]*[》”」"]/g, '')
  const record = academicRecordClause(question)
  const value = record?.clause || question
  if (/(?:写|开发|实现|解释|调试|优化).*(?:代码|算法|函数|接口|组件|脚本)/.test(value)
    || !record && academicPolicyTerms.test(value) && !question.split(academicClauses).some(requestsTranscriptFile)) return null
  if (/新增|新建|添加|导入课程|课表|上课|教学安排/.test(value)) return null
  if (isAcademicGuidanceQuestion(value)) return null
  if (!reviewStatus.test(value) && !transcript.test(value) && !recordChange.test(question)) {
    const course = resolveCourseGradeIntent(original, previous)
    if (course) return course
    const followup = summaryFollowup(question, previous)
    if (followup) return followup
  }
  if (
    !/成绩|绩点|GPA|学号/i.test(value) ||
    (!record && /如何|怎么算|怎么计算|怎么提升|如何提升|什么是/.test(value))
  )
    return null
  if (recordChange.test(value)) return { kind: 'READ_ONLY' }
  const kind = /学号/.test(value) ? 'NUMBER' : /绩点|GPA/i.test(value) ? 'GPA' : 'GRADES'
  if (record && !ownTarget.test(record.target)) {
    const { terms, rest } = academicPeriodRequest(record.target)
    if (kind === 'NUMBER' || !terms.length || !ownTarget.test(rest.replace(summaryConnectors, ''))) return { kind: 'DENIED' }
  }
  if (!record && question.split(academicClauses).some(requestsTranscriptFile)) {
    return { kind: /我的|本人|我自己|自己的/.test(value) ? 'GRADES' : 'DENIED' }
  }
  if (
    /(?:同学|学生|老师|全班|班里|别人的|他|她).*(?:成绩|绩点|GPA|学号)/i.test(value) &&
    !/我(?:自己)?的|本人/.test(value)
  )
    return { kind: 'DENIED' }
  const { terms, rest } = academicPeriodRequest(value)
  const scopedGrades = terms.length && /^(?:我(?:自己)?的?|本人的?|自己的?)?的?(?:期末|总评|课程)?成绩[。！？!?]*$/.test(rest.replace(/\s+/g, ''))
  if (/我的|本人|我自己|查|看|调取|读取|打开|下载|导出|多少|成绩呢|绩点呢|学号呢/i.test(value) || terms.length && kind === 'GPA' || scopedGrades)
    return kind === 'NUMBER' ? { kind } : summaryIntent(kind, terms, value)
  return null
}

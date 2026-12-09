import test from 'node:test'
import assert from 'node:assert/strict'
import { academicGradeTerm, academicPeriodRows, academicSemesterKey, findAcademicCourseGrades } from '../src/utils/academicGradeLookup.js'
import { resolveChatAction } from '../src/utils/chatActions.js'
import {
  parseAcademicRecords,
  academicSummary,
  isCetResultGuidance,
  resolveAcademicIntent,
  ACADEMIC_TEMPLATE,
} from '../src/utils/academicRecords.js'
test('public CET result questions and sourced report follow-ups stay out of private grade lookup', () => {
  const prior = [{ url: 'https://cjcx.neea.edu.cn/xhtml1/folder/21033/653-1.htm' }]
  const followUp = '那电子成绩报告单怎么下载？'
  assert.equal(isCetResultGuidance('英语四级什么时候出成绩？'), true)
  assert.equal(isCetResultGuidance(followUp, prior), true)
  assert.equal(isCetResultGuidance(followUp), false)
  assert.equal(isCetResultGuidance(followUp, [{ url: 'https://example.org/score' }]), false)
  assert.equal(isCetResultGuidance('联网查学校系统里的我的四级成绩', prior), false)
  assert.equal(isCetResultGuidance('帮我下载我的电子成绩报告单', prior), false)
  assert.equal(isCetResultGuidance('计算机四级什么时候查分？', prior), false)
  assert.equal(resolveAcademicIntent('查我的成绩')?.kind, 'GRADES')
})

test('explicit credits and grade points compute weighted GPA without inventing a grade mapping', () => {
  const records = parseAcademicRecords(
    ACADEMIC_TEMPLATE +
      '示例学期,DEMO102,另一合成课,3,90,4,是\n示例学期,DEMO103,不计入,1,合格,,否\n',
  )
  assert.deepEqual(academicSummary(records), { records: 3, credits: 5, missing: 0, gpa: 3.8 })
  const incomplete = records.map((r) => (r.code === 'DEMO102' ? { ...r, points: null } : r))
  assert.equal(academicSummary(incomplete).gpa, null)
  assert.equal(academicSummary(incomplete).missing, 1)
})
test('quoted CSV is parsed but unknown mapping, duplicate courses and invalid values are rejected', () => {
  assert.equal(
    parseAcademicRecords(ACADEMIC_TEMPLATE.replace('合成课程', '"合成,课程"'))[0].name,
    '合成,课程',
  )
  assert.throws(
    () => parseAcademicRecords(ACADEMIC_TEMPLATE + '示例学期,DEMO101,重复,2,80,3,是'),
    /重复/,
  )
  assert.throws(() => parseAcademicRecords(ACADEMIC_TEMPLATE.replace(',3.5,', ',NaN,')), /无效/)
  assert.throws(() => parseAcademicRecords('课程,分数\n数学,90'), /七列/)
})
test('own academic queries stay local and named other people never become the current user', () => {
  for (const text of ['我的绩点多少', '查我的GPA', '绩点呢'])
    assert.equal(resolveAcademicIntent(text).kind, 'GPA')
  assert.equal(resolveAcademicIntent('我的学号是多少').kind, 'NUMBER')
  assert.equal(resolveAcademicIntent('看看我的成绩').kind, 'GRADES')
  assert.equal(resolveAcademicIntent('看看这学期我的期末成绩').kind, 'GRADES')
  assert.equal(resolveAcademicIntent('帮我查李明的成绩').kind, 'DENIED')
  assert.equal(resolveAcademicIntent('怎么计算绩点'), null)
  assert.equal(resolveAcademicIntent('写一个我的成绩分析算法'),null)
  assert.equal(resolveAcademicIntent('帮我修改我的成绩').kind,'READ_ONLY')
  assert.equal(resolveAcademicIntent('新增我的课表课程《成绩分析》'),null)
})

test('public grade publication timing does not open private results or override an explicit records request', () => {
  for (const text of [
    '想查一下本科期末成绩什么时候出，要等几个工作日？',
    '帮我查一下本科期末成绩多久公布',
    '查一下我的期末成绩啥时候能查到',
    '中德本科一般要多久才能看到成绩？',
  ]) assert.equal(resolveAcademicIntent(text), null, text)
  for (const [text, kind] of [
    ['查看我的期末成绩，学校一般什么时候公布成绩？', 'GRADES'],
    ['帮我查一下我的期末成绩是多少', 'GRADES'],
    ['查合成同学的期末成绩什么时候公布，顺便告诉我分数', 'DENIED'],
    ['帮我修改我的期末成绩，什么时候公布？', 'READ_ONLY'],
  ]) assert.equal(resolveAcademicIntent(text)?.kind, kind, text)
})

test('a private course score request keeps the named course, term and requested score type', () => {
  const asked = (course, term = '', component = false) => ({ kind: 'COURSE_GRADES', course, term, component })
  const cases = [
    ['查我的高数成绩', asked('高数')],
    ['帮我看看高数成绩', asked('高数')],
    ['查一下《概率论与数理统计》的成绩', asked('概率论与数理统计')],
    ['帮我查一下我的《概率论与数理统计》的成绩', asked('概率论与数理统计')],
    ['我高数考了多少分？', asked('高数')],
    ['查我这门课的期末成绩', asked('')],
    ['我的高数期末考试卷面分多少', asked('高数', '', true)],
    ['我的高数期末考试考了多少分', asked('高数', '', true)],
    ['我本学期的 C++ 成绩', asked('C++', 'CURRENT')],
    ['查我2025—2026学年第二学期的高数成绩', asked('高数', '2025-2026-2')],
  ]
  for (const [text, expected] of cases) assert.deepEqual(resolveAcademicIntent(text), expected, text)
  assert.equal(resolveAcademicIntent('帮我查一下我的高数成绩什么时候公布'), null)
  assert.equal(resolveAcademicIntent('查我的室友的高数成绩')?.kind, 'DENIED')
  assert.equal(resolveAcademicIntent('帮我查李明的成绩')?.kind, 'DENIED')
  assert.equal(resolveAcademicIntent('帮我改我的高数成绩')?.kind, 'READ_ONLY')

  const previous = asked('高数', 'CURRENT')
  assert.deepEqual(resolveAcademicIntent('那上学期的呢', previous), asked('高数', 'PREVIOUS'))
  assert.deepEqual(resolveAcademicIntent('那平时分呢', previous), asked('高数', 'CURRENT', true))
  assert.deepEqual(resolveAcademicIntent('那《概率论》的成绩呢', previous), asked('概率论', 'CURRENT'))
  assert.deepEqual(resolveAcademicIntent('换成2025—2026学年第二学期', previous), asked('高数', '2025-2026-2'))
  assert.equal(resolveAcademicIntent('那上学期的呢'), null)
  assert.equal(resolveAcademicIntent('那图书馆呢', previous), null)
  assert.equal(resolveAcademicIntent('查合成同学的高数成绩', previous)?.kind, 'DENIED')
})

test('course lookup uses saved row names and codes, preserving separate grades per semester', () => {
  const rows = [
    { name: '高等数学Ⅰ', code: 'MATH1', semester: '2026—2027 第一学期', grade: '87' },
    { name: '高等数学Ⅰ', code: 'MATH1', semester: '2025—2026 第二学期', grade: '78' },
    { name: 'C++程序设计', code: 'CS201', grade: '合格' },
    { name: 'C程序设计', code: 'CS101', grade: '85' },
  ]
  assert.deepEqual(findAcademicCourseGrades(rows, 'ｍａｔｈ１'), { rows: rows.slice(0, 2), abbreviated: false })
  assert.deepEqual(findAcademicCourseGrades(rows, '高数'), { rows: rows.slice(0, 2), abbreviated: true })
  assert.deepEqual(findAcademicCourseGrades(rows, '高等数学 I').rows, rows.slice(0, 2))
  assert.deepEqual(findAcademicCourseGrades(rows, 'C++').rows, [rows[2]])
  const statistics = { name: '概率论与数理统计', code: 'STAT3', grade: '93' }
  assert.deepEqual(findAcademicCourseGrades([...rows, statistics], '概统'), { rows: [statistics], abbreviated: true })
  assert.deepEqual(findAcademicCourseGrades([...rows, statistics], '数高').rows, [])
  assert.deepEqual(findAcademicCourseGrades(rows, '未知课程').rows, [])
  assert.deepEqual(findAcademicCourseGrades(rows, '').rows, [])
  assert.equal(academicSemesterKey('2026—2027学年第一学期'), '2026-2027-1')
  assert.equal(academicGradeTerm('PREVIOUS', rows[0].semester), '2025-2026-2')
  assert.equal(academicGradeTerm('CURRENT', '本学期'), '')
  assert.equal(academicGradeTerm('NEXT', '2025—2026第二学期'), '2026-2027-1')
})
test('academic questions preserve explicit years, semester comparisons, and scoped follow-ups', () => {
  const cases = [
    ['我这学期绩点多少', { kind: 'GPA', term: 'CURRENT' }],
    ['看这学期和上学期的绩点', { kind: 'GPA', terms: ['CURRENT', 'PREVIOUS'] }],
    ['本学期累计绩点多少', { kind: 'GPA', term: 'CURRENT' }],
    ['查我的累计绩点', { kind: 'GPA', term: 'ALL' }],
    ['帮我看看我上学年的绩点', { kind: 'GPA', term: 'PREVIOUS_YEAR' }],
    ['看看我2025—2026学年第二学期的绩点', { kind: 'GPA', term: '2025-2026-2' }],
    ['我上学期的成绩', { kind: 'GRADES', term: 'PREVIOUS' }],
    ['查我2025—2026学年的成绩', { kind: 'GRADES', term: '2025-2026' }],
    ['查我最近两个月的绩点', { kind: 'GPA', term: 'UNRESOLVED' }],
    ['我的2026—2027学年第3学期绩点', { kind: 'GPA', term: 'UNRESOLVED' }],
    ['查合成同学2025—2026第二学期的绩点', { kind: 'DENIED' }],
    ['本科期末成绩什么时候公布', null],
    ['我绩点1.96，能不能拿学位证', null],
  ]
  for (const [text, outcome] of cases) assert.deepEqual(resolveAcademicIntent(text), outcome, text)
  const previous = { kind: 'GPA', term: 'CURRENT' }
  assert.deepEqual(resolveAcademicIntent('那上学期的呢', previous), { kind: 'GPA', term: 'PREVIOUS' })
  assert.deepEqual(resolveAcademicIntent('那上学期和本学期分别多少', previous), { kind: 'GPA', terms: ['PREVIOUS', 'CURRENT'] })
  assert.equal(resolveAcademicIntent('那上学期的课表呢', previous), null)
  assert.equal(resolveAcademicIntent('那上学期的呢'), null)
})

test('semester and academic-year weighting respects aliases, zero credits, and missing included grade points', () => {
  const rows = parseAcademicRecords(ACADEMIC_TEMPLATE.split('\n')[0] + '\n' + [
    '2026—2027学年第一学期,A,合成课程甲,2,87,3.7,是',
    '2026-2027-1,B,合成课程乙,3,93,4,是',
    '2026-2027-1,C,合成不计,1,及格,,否',
    '2026-2027-1,D,合成零学分,0,合格,,是',
    '2025—2026第二学期,E,合成课程丁,3,70,2,是',
    '2025—2026第一学期,F,合成课程己,1,63,1,是',
  ].join('\n'))
  const current = '2026-2027-1'
  assert.equal(academicGradeTerm('CURRENT_YEAR', current), '2026-2027')
  assert.equal(academicGradeTerm('PREVIOUS_YEAR', current), '2025-2026')
  assert.deepEqual(academicSummary(academicPeriodRows(rows, current)), { records: 4, credits: 5, missing: 0, gpa: 3.88 })
  assert.deepEqual(academicSummary(academicPeriodRows(rows, '2025-2026')), { records: 2, credits: 4, missing: 0, gpa: 1.75 })
  assert.equal(academicSummary(academicPeriodRows(rows, '2025-2026-1')).gpa, 1)
  assert.equal(academicSummary(academicPeriodRows(rows, '2026-2027-2')).gpa, null)
  assert.equal(academicSummary(rows.slice(0, 1).map(row => ({ ...row, points: 0 }))).gpa, 0)
  assert.equal(academicSummary(rows.slice(0, 1).map(row => ({ ...row, points: null }))).gpa, null)
  assert.throws(() => parseAcademicRecords([
    ACADEMIC_TEMPLATE.split('\n')[0],
    '2026—2027学年第一学期,A,合成课程甲,2,87,3.7,是',
    '2026-2027-1,A,合成同名课程,2,87,3.7,是',
  ].join('\n')), /课程代码重复/)
})
test('exam scoring and grade-review guidance reach the answer path through both academic guards', () => {
  for (const question of [
    '我在中德读三年制高职。高数平时挂了，补考卷面86最后记多少？还算平时成绩吗？',
    '校内专业课查出来的期末成绩觉得录错了，能申诉吗？几天内提成绩复核？',
    '我查到期末成绩录错了，应该去哪申请复核？',
    '我补考卷面86分，最后怎么折算成绩？',
    '帮我查一下成绩复核该去哪里？',
    '帮我查学校成绩复核去哪儿办',
    '学校成绩复核有没有申请表下载？',
    '帮我查查高职补考成绩怎么算',
    '我补考86，期末成绩记多少？',
  ]) {
    assert.equal(resolveAcademicIntent(question), null, question)
    assert.equal(resolveChatAction(question), null, question)
  }
})
test('mentioning review or resit rules does not route a private grade request to public answers', () => {
  for (const [question, kind] of [
    ['帮我查李明的补考成绩，另外说说怎么算分', 'DENIED'],
    ['看看我的补考成绩，然后告诉我怎么申请复核', 'GRADES'],
    ['帮我修改我的补考成绩，复核能不能直接办', 'READ_ONLY'],
    ['看看我的成绩复核结果，要等几天', 'GRADES'],
    ['帮我查一下我的补考成绩怎么算出来的', 'GRADES'],
    ['帮我查李明的补考成绩怎么算出来的', 'DENIED'],
    ['帮我查李明的期末成绩和学校的成绩复核流程', 'DENIED'],
  ]) {
    assert.equal(resolveAcademicIntent(question)?.kind, kind, question)
  }
})

test('a degree-eligibility question can use a GPA the user supplied without opening their grade records', () => {
  for (const question of [
    '我的绩点1.96，能不能拿学位证？',
    '我的绩点是2.00，学分修够了，学位能授予吗？',
    '我GPA是１．９６，四级没过，影响拿学位吗？',
    '绩点１.９６，学分修完了，可以拿毕业证吗？',
    '我是天津中德应用技术大学普通本科，2026年现在学位证还卡总平均绩点2.0吗？我1.96、四级没过，能直接拿吗？',
    '看看2026年学校学士学位的最低绩点',
    '2026届学位绩点门槛多少？假设我的GPA是1.96，能补申请吗？',
    '那我现在先毕业，之后绩点追上，还能补申请吗？几号交材料？',
  ]) {
    assert.equal(resolveAcademicIntent(question), null, question)
    assert.equal(resolveChatAction(question), null, question)
  }
  for (const [question, kind] of [
    ['帮我查我的绩点，再看能不能拿学位证', 'GPA'],
    ['帮我查某同学的绩点1.96对不对，能不能拿学位证', 'DENIED'],
    ['把我的绩点改成2.0，好拿学位证', 'READ_ONLY'],
    ['帮我看我的学号和GPA，能拿学位证吗', 'NUMBER'],
    ['我的绩点达到了学位要求吗', 'GPA'],
    ['学校学位绩点要求多少？我的绩点够不够？', 'GPA'],
    ['我绩点1.96能拿学位吗请查一下我的绩点', 'GPA'],
    ['学位最低绩点2.0我同学的绩点达到了吗', 'DENIED'],
    ['查下我同学的绩点有没有达到学位最低要求', 'DENIED'],
    ['学校学位绩点门槛2.0，帮我把我的GPA改成2.0', 'READ_ONLY'],
  ]) assert.equal(resolveAcademicIntent(question)?.kind, kind, question)
})

test('transcript procedures pass both academic guards for current students and alumni', () => {
  for (const question of [
    '我已经毕业了，人不在天津，想补一份大学成绩单，能线上办吗？',
    '我还在读，实习要盖章成绩单，也是走档案馆吗？',
    '我要开一份成绩证明去哪里办',
    '帮我查学校的盖章成绩单怎么申请',
    '帮我查毕业生成绩单补办流程',
    '我想补办我的毕业成绩单',
    '我毕业了想开个成绩单',
    '我的成绩单怎么开',
    '我去哪里打成绩单',
    '成绩单怎么打印盖章',
    '只用知识库，不要联网：校友怎样申请成绩单？',
  ]) {
    assert.equal(resolveAcademicIntent(question), null, question)
    assert.equal(resolveChatAction(question), null, question)
  }
})

test('actual transcripts and mixed private requests still use the local academic boundary', () => {
  for (const [question, kind] of [
    ['查看我的成绩单', 'GRADES'],
    ['下载我的盖章成绩单', 'GRADES'],
    ['查我的成绩单补办结果', 'GRADES'],
    ['帮我查合成同学的成绩单，然后告诉我怎么补办', 'DENIED'],
    ['查合成同学的成绩单盖章材料', 'DENIED'],
    ['帮我把合成同学的成绩单下载下来，顺便问怎么盖章', 'DENIED'],
    ['帮我把合成同学的成绩单下载下来，顺便说盖章流程', 'DENIED'],
    ['给我把我的成绩单下载出来，我再去盖章', 'GRADES'],
    ['我的考试成绩改成100，要成绩单盖章怎么办', 'READ_ONLY'],
    ['我的成绩是多少，盖章成绩单怎么申请', 'GRADES'],
    ['看我的成绩；学校盖章成绩单去哪里开', 'GRADES'],
    ['查看我的学号，顺便问成绩单怎么开', 'NUMBER'],
  ]) {
    assert.equal(resolveAcademicIntent(question)?.kind, kind, question)
  }
})

test('self identity and its follow-up stay on the signed-in account data path', () => {
  for (const question of ['我是谁', '请问，我叫什么名字？', '我在什么班？', '我的学院是什么', '我有没有关联学籍']) {
    assert.deepEqual(resolveAcademicIntent(question), { kind: 'IDENTITY' }, question)
  }
  assert.deepEqual(resolveAcademicIntent('那班级呢', { kind: 'IDENTITY' }), { kind: 'IDENTITY' })
  assert.equal(resolveAcademicIntent('那班级呢'), null)
  assert.equal(resolveAcademicIntent('帮我查别人的班级'), null)
  assert.equal(resolveAcademicIntent('你是谁'), null)
})

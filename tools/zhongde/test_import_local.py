import sqlite3
import unittest
from import_local import SCHEMA,import_records,apply_known_transfer,lesson_roster,summary,overlap_candidates,parse_timetable,normalize_merged_periods,parse_roster

class IntakeTest(unittest.TestCase):
 def setUp(self):
  self.db=sqlite3.connect(':memory:');self.db.executescript(SCHEMA)
  self.students=[dict(number='demo12',name='柳同学（合成）',class_id=2),dict(number='demo13',name='测试同学',class_id=2)]
  self.arrangements=[dict(class_id=2,course='合成课程',code='DEMO.01',teacher='同名教师',weekday=1,first_period=1,last_period=2,weeks='1-16',room='模拟教室')]
  import_records(self.db,self.students,self.arrangements,'demo')
 def tearDown(self):self.db.close()
 def test_spreadsheet_error_rolls_back_the_whole_new_import(self):
  before=self.db.execute('SELECT COUNT(*) FROM students').fetchone()[0]
  for value in ('#N/A','N/A','#VALUE!','#REF!','#DIV/0!','#NAME?','#NUM!','#NULL!','#SPILL!','#CALC!'):
   with self.assertRaises(ValueError):import_records(self.db,[dict(number='new-valid',name='合成有效',class_id=2),dict(number=value,name='合成错误',class_id=2)],[],'error')
   self.assertEqual(before,self.db.execute('SELECT COUNT(*) FROM students').fetchone()[0])
 def test_unregistered_roster_and_idempotence(self):
  import_records(self.db,self.students,self.arrangements,'demo')
  self.assertEqual(summary(self.db)['students'],2);self.assertEqual(summary(self.db)['arrangements'],1)
  self.assertEqual(summary(self.db)['verified_lessons'],0)
 def test_transfer_is_not_reactivated(self):
  apply_known_transfer(self.db);import_records(self.db,self.students,self.arrangements,'demo')
  self.assertEqual(summary(self.db)['active_by_class'],{2:1});self.assertEqual(summary(self.db)['students'],2)
  self.assertEqual(self.db.execute("SELECT destination,effective_date FROM memberships WHERE status='transfer_out'").fetchone(),(None,None))
 def test_name_is_never_authorization(self):
  for identity in ('同名教师','admin','demo'):
   with self.assertRaises(PermissionError):lesson_roster(self.db,identity,'anything')
 def test_verified_own_lesson_only_and_active_members(self):
  self.db.execute("INSERT INTO verified_staff VALUES ('staff-1','employee-1','account-1','reviewer','private-evidence')")
  arrangement=self.db.execute('SELECT id FROM arrangements').fetchone()[0]
  self.db.execute("INSERT INTO verified_lessons VALUES ('lesson',?,'staff-1','2030-01-01T08:00:00+08:00','2030-01-01T09:00:00+08:00')",(arrangement,))
  self.db.executemany("INSERT INTO lesson_members VALUES ('lesson',?,2)",[(s['number'],) for s in self.students])
  self.assertEqual(len(lesson_roster(self.db,'account-1','lesson')),2)
  with self.assertRaises(PermissionError):lesson_roster(self.db,'account-2','lesson')
  apply_known_transfer(self.db);self.assertEqual(len(lesson_roster(self.db,'account-1','lesson')),1)
 def test_duplicate_and_changed_identity_refused(self):
  with self.assertRaises(ValueError):import_records(self.db,self.students*2,[],'duplicate')
  with self.assertRaises(ValueError):import_records(self.db,[dict(number='demo12',name='冒领',class_id=2)],[],'changed')
 def test_same_label_is_only_candidate(self):
  other=dict(self.arrangements[0],class_id=3,code='DEMO.02')
  import_records(self.db,[],[other],'second')
  self.assertEqual(summary(self.db)['teacher_labels'],1)
  self.assertEqual(self.db.execute('SELECT COUNT(*) FROM verified_staff').fetchone()[0],0)
 def test_pending_has_no_times_or_permissions(self):
  self.assertEqual(self.db.execute('SELECT status,first_monday,start_time,end_time FROM arrangements').fetchone(),('pending',None,None,None))
  self.assertEqual(self.db.execute('SELECT COUNT(*) FROM lesson_members').fetchone()[0],0)

 def test_changed_class_requires_review(self):
  with self.assertRaises(ValueError):import_records(self.db,[dict(self.students[0],class_id=3)],[],'moved')
  self.assertEqual(summary(self.db)['active_by_class'],{2:2})
 def test_overlapping_candidates_do_not_enroll_students(self):
  a=self.arrangements[0];b=dict(a,code='DEMO.02');c=dict(a,class_id=3)
  self.assertEqual(overlap_candidates([a,b,c]),[(0,1)])
  import_records(self.db,[],[b,c],'overlap')
  self.assertEqual(self.db.execute('SELECT COUNT(*) FROM lesson_members').fetchone()[0],0)
 def test_html_disguised_as_xls_rowspan_and_parse_failure(self):
  from tempfile import TemporaryDirectory
  from pathlib import Path
  with TemporaryDirectory() as tmp:
   p=Path(tmp)/'fixture.xls'
   p.write_text('<table id="manualArrangeCourseTable"><tr><th>节次</th><th>一</th><th>二</th></tr><tr><td>1</td><td rowspan="2">模拟课程 (DEMO01.01) (合成教师)<br>(1-8 模拟教室)</td><td></td></tr><tr><td>2</td><td>其他课程 (DEMO02.01) (另一教师)<br>(9-16 模拟教室)</td></tr></table>')
   a,b=parse_timetable(p,1)
   self.assertEqual((a['weekday'],a['first_period'],a['last_period']),(1,1,2))
   self.assertEqual((b['weekday'],b['first_period'],b['last_period']),(2,2,2))
   p.write_text('<table id="manualArrangeCourseTable"><tr><th>节</th></tr><tr><td>1</td><td>未知格式</td></tr></table>')
   with self.assertRaises(ValueError):parse_timetable(p,1)

class MergedPeriodTest(unittest.TestCase):
 def fixtures(self):
  a=dict(class_id=1,course='合成数学',code='M.1',teacher='合成教师',weekday=1,first_period=1,last_period=2,weeks='1-5',room='A')
  b=dict(a,course='合成思政',code='P.1',first_period=3,last_period=4,room='B')
  return [a,b,dict(a,class_id=2,last_period=4),dict(b,class_id=2,first_period=1)]
 def test_exact_cross_class_anchor_corrects_but_never_grants(self):
  raw=self.fixtures();fixed,audit=normalize_merged_periods(raw)
  self.assertEqual([(a['first_period'],a['last_period']) for a in fixed],[(1,2),(3,4),(1,2),(3,4)])
  self.assertEqual(len(audit),2);self.assertEqual(raw[2]['last_period'],4)
  db=sqlite3.connect(':memory:');db.executescript(SCHEMA)
  import_records(db,[],raw,'one');import_records(db,[],raw,'one')
  self.assertEqual(db.execute('SELECT COUNT(*) FROM arrangements').fetchone()[0],4)
  self.assertEqual(db.execute('SELECT COUNT(*) FROM candidate_corrections').fetchone()[0],2)
  self.assertEqual(db.execute('SELECT COUNT(*) FROM verified_lessons').fetchone()[0],0)
 def test_different_teacher_room_or_ambiguous_anchor_stays_pending(self):
  for field in ('teacher','room','weeks','code'):
   raw=self.fixtures();raw[0][field]='different';self.assertEqual(normalize_merged_periods(raw)[0][2]['last_period'],4)
  raw=self.fixtures();raw.append(dict(raw[0],class_id=3,last_period=3))
  self.assertEqual(normalize_merged_periods(raw)[0][2]['last_period'],4)

class RosterErrorTest(unittest.TestCase):
 def test_excel_error_cells_are_not_accepted_as_unique_student_numbers(self):
  import tempfile
  from pathlib import Path
  import openpyxl
  with tempfile.TemporaryDirectory() as folder:
   path=Path(folder)/'synthetic.xlsx';book=openpyxl.Workbook();sheet=book.active
   sheet.append(['合成名册']);sheet.append(['姓名','学号','班级']);sheet.append(['合成学生','#N/A','2']);book.save(path);book.close()
   with self.assertRaises(ValueError):parse_roster(path)

if __name__=='__main__':unittest.main()

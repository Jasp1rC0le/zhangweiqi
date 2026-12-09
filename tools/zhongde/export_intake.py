"""Export only whitelisted fields for the application intake endpoint, locally."""
import json,os,sqlite3
from pathlib import Path
from import_local import stable
root=Path(__file__).resolve().parents[2]
directory=root/'.local/private';db=sqlite3.connect(directory/'zhongde.sqlite3');db.row_factory=sqlite3.Row
students=[dict(number=r['number'],name=r['name'],classNumber=r['class_id'],status=r['status']) for r in db.execute('SELECT s.number,s.name,m.class_id,m.status FROM students s JOIN memberships m ON m.student=s.number')]
candidates=[dict(key=r['id'],classNumber=r['class_id'],course=r['course'],code=r['code'],teacherLabel=r['label'],weekday=r['weekday'],firstPeriod=r['first_period'],lastPeriod=r['last_period'],weeks=r['weeks'],room=r['room']) for r in db.execute('SELECT a.*,s.label FROM arrangements a JOIN staff_candidates s ON s.id=a.teacher_candidate')]
path=directory/'application-intake.json'
old=os.umask(0o077)
try:path.write_text(json.dumps(dict(students=students,candidates=candidates),ensure_ascii=False));path.chmod(0o600)
finally:os.umask(old)
assert path.stat().st_size<=100000
print('Private application payload exported:',len(students),'students,',len(candidates),'pending arrangements;',path.stat().st_size,'bytes')

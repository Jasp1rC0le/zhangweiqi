"""Private, offline intake. Never connects to the application's production database.
Source labels are candidates, not people or authorization. No account creation.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import sqlite3
from html.parser import HTMLParser

SCHEMA = '''
PRAGMA foreign_keys=ON;
CREATE TABLE IF NOT EXISTS students(number TEXT PRIMARY KEY,name TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS memberships(student TEXT REFERENCES students(number),class_id INTEGER CHECK(class_id BETWEEN 1 AND 4),status TEXT NOT NULL CHECK(status IN ('active','transfer_out')),destination INTEGER,effective_date TEXT,PRIMARY KEY(student,class_id));
CREATE TABLE IF NOT EXISTS staff_candidates(id TEXT PRIMARY KEY,label TEXT NOT NULL,kind TEXT NOT NULL CHECK(kind IN ('teacher','counselor')));
CREATE TABLE IF NOT EXISTS arrangements(id TEXT PRIMARY KEY,class_id INTEGER NOT NULL,course TEXT NOT NULL,code TEXT NOT NULL,teacher_candidate TEXT REFERENCES staff_candidates(id),weekday INTEGER NOT NULL,first_period INTEGER NOT NULL,last_period INTEGER NOT NULL,weeks TEXT NOT NULL,room TEXT NOT NULL,status TEXT NOT NULL DEFAULT 'pending' CHECK(status='pending'),first_monday TEXT,start_time TEXT,end_time TEXT);
CREATE TABLE IF NOT EXISTS candidate_scopes(candidate TEXT REFERENCES staff_candidates(id),class_id INTEGER NOT NULL,status TEXT NOT NULL DEFAULT 'pending' CHECK(status='pending'),PRIMARY KEY(candidate,class_id));
CREATE TABLE IF NOT EXISTS candidate_corrections(source_key TEXT PRIMARY KEY,old_first INTEGER,old_last INTEGER,new_first INTEGER,new_last INTEGER,evidence TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS imports(digest TEXT PRIMARY KEY,kind TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS verified_staff(id TEXT PRIMARY KEY,staff_number TEXT UNIQUE NOT NULL,account_id TEXT UNIQUE NOT NULL,reviewer TEXT NOT NULL,evidence_ref TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS verified_lessons(id TEXT PRIMARY KEY,arrangement TEXT REFERENCES arrangements(id),staff_id TEXT REFERENCES verified_staff(id),starts_at TEXT NOT NULL,ends_at TEXT NOT NULL);
CREATE TABLE IF NOT EXISTS lesson_members(lesson TEXT REFERENCES verified_lessons(id),student TEXT REFERENCES students(number),class_id INTEGER NOT NULL,PRIMARY KEY(lesson,student));
'''

ACADEMIC_ERRORS = frozenset(('#N/A','N/A','NAN','#VALUE!','#REF!','#DIV/0!','#NAME?','#NUM!','#NULL!','#SPILL!','#CALC!','#GETTING_DATA'))

def validate_number(number):
    if not number or str(number).strip().upper() in ACADEMIC_ERRORS:
        raise ValueError('Spreadsheet error is not a student number; verify the private source')

def stable(*parts):
    return hashlib.sha256(json.dumps(parts,ensure_ascii=False).encode()).hexdigest()

def connect(path):
    path=Path(path).resolve()
    if '.local/private' not in path.as_posix():
        raise ValueError('Database must be under .local/private')
    path.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
    path.parent.chmod(0o700)
    old=os.umask(0o077)
    try: db=sqlite3.connect(path)
    finally: os.umask(old)
    path.chmod(0o600)
    db.executescript(SCHEMA)
    return db

class Grid(HTMLParser):
    def __init__(self):
        super().__init__();self.active=False;self.row=-1;self.col=0;self.occupied={};self.cells=[];self.current=None
    def handle_starttag(self,tag,attrs):
        a=dict(attrs)
        if tag=='table' and a.get('id')=='manualArrangeCourseTable':self.active=True
        if not self.active:return
        if tag=='tr':self.row+=1;self.col=0
        if tag in ('td','th'):
            while (self.row,self.col) in self.occupied:self.col+=1
            span=int(a.get('rowspan',1));width=int(a.get('colspan',1))
            self.current=[self.row,self.col,span,[]]
            for r in range(self.row,self.row+span):
                for c in range(self.col,self.col+width):self.occupied[r,c]=True
            self.col+=width
        if tag=='br' and self.current:self.current[3].append('\n')
    def handle_data(self,data):
        if self.current:self.current[3].append(data)
    def handle_endtag(self,tag):
        if tag in ('td','th') and self.current:
            self.cells.append((*self.current[:3],''.join(self.current[3]).strip()));self.current=None
        if tag=='table':self.active=False

def parse_timetable(path,class_id):
    grid=Grid();grid.feed(Path(path).read_text(encoding='utf-8-sig'))
    results=[]
    pattern=re.compile(r'([^\n]+?)\s*\(([A-Za-z0-9]+\.[0-9]+)\)\s*\(([^()]+)\)\s*\((\d+(?:-\d+)?(?:[,，]\d+(?:-\d+)?)*)\s+(.+?)\)\s*(?=\n[^\s]|\Z)',re.S)
    for row,col,span,text in grid.cells:
        if not text or col==0 or row==0:continue
        matches=list(pattern.finditer(text))
        # Fail closed instead of silently losing an unrecognized arrangement.
        rest=pattern.sub('',text).strip()
        if rest:raise ValueError('Unrecognized timetable cell; private source needs parser review')
        for m in matches:
            course,code,teacher,weeks,room=(x.strip() for x in m.groups())
            results.append(dict(class_id=class_id,course=course,code=code,teacher=teacher,weekday=col,first_period=row,last_period=row+span-1,weeks=weeks,room=room))
    if not results:raise ValueError('No timetable arrangements')
    return results

def normalize_merged_periods(arrangements):
    """Resolve a merged grid block only from one unambiguous cross-class teaching-group anchor.
    Preserve order/source keys. Never infer from name alone or resolve conflicting anchors.
    """
    result=[];corrections=[]
    identity=('course','code','teacher','weekday','weeks','room')
    for source in arrangements:
        row=dict(source)
        shared_block=any(other is not source and other['class_id']==source['class_id'] and other['weekday']==source['weekday'] and other['first_period']==source['first_period'] and other['last_period']==source['last_period'] and other['code']!=source['code'] for other in arrangements)
        anchors=[a for a in arrangements if a['class_id']!=source['class_id'] and all(a[k]==source[k] for k in identity) and source['first_period']<=a['first_period']<=a['last_period']<=source['last_period'] and (a['first_period'],a['last_period'])!=(source['first_period'],source['last_period'])]
        periods={(a['first_period'],a['last_period']) for a in anchors}
        if shared_block and len(periods)==1 and '体育' not in source['course']:
            row['first_period'],row['last_period']=next(iter(periods))
            corrections.append({'source_key':stable(source),'class_id':source['class_id'],'before':[source['first_period'],source['last_period']],'after':[row['first_period'],row['last_period']],'anchor_classes':sorted({a['class_id'] for a in anchors})})
        result.append(row)
    return result,corrections

def parse_roster(path):
    import openpyxl
    book=openpyxl.load_workbook(path,read_only=True,data_only=True)
    sheet=book.active
    headers=next(sheet.iter_rows(min_row=2,max_row=2,max_col=14,values_only=True))
    required={k:headers.index(k) for k in ('姓名','学号','班级')}
    result=[]
    for row in sheet.iter_rows(min_row=3,max_col=10,values_only=True):
        values={k:row[i] for k,i in required.items()}
        if all(x is None for x in values.values()):continue
        number=str(values['学号'] or '').strip();name=str(values['姓名'] or '').strip()
        validate_number(number)
        class_text=str(values['班级'] or '').strip()
        m=re.search(r'([1-4])(?:班)?$',class_text)
        if not number or not name or not m:raise ValueError('Missing or invalid roster identity')
        result.append(dict(number=number,name=name,class_id=int(m[1])))
    book.close()
    if len({r['number'] for r in result})!=len(result):raise ValueError('Duplicate student number')
    return result

def import_records(db,students,arrangements,digest):
    if len({s['number'] for s in students})!=len(students):raise ValueError('Duplicate student number')
    with db:
        for s in students:
            validate_number(s['number'])
            existing_classes=[r[0] for r in db.execute('SELECT class_id FROM memberships WHERE student=?',(s['number'],))]
            if existing_classes and s['class_id'] not in existing_classes:raise ValueError('Class changed; reviewed transfer required')
            old=db.execute('SELECT name FROM students WHERE number=?',(s['number'],)).fetchone()
            if old and old[0]!=s['name']:raise ValueError('Identity changed; administrator review required')
            db.execute('INSERT OR IGNORE INTO students VALUES (?,?)',(s['number'],s['name']))
            # Never reactivate a reviewed transfer on reimport.
            db.execute("INSERT OR IGNORE INTO memberships VALUES (?,?,'active',NULL,NULL)",(s['number'],s['class_id']))
        normalized,corrections=normalize_merged_periods(arrangements)
        correction_by_key={c['source_key']:c for c in corrections}
        for source,a in zip(arrangements,normalized):
            teacher_id=stable('source-label',a['teacher'])
            db.execute("INSERT OR IGNORE INTO staff_candidates VALUES (?,?,'teacher')",(teacher_id,a['teacher']))
            db.execute('INSERT OR IGNORE INTO candidate_scopes(candidate,class_id) VALUES (?,?)',(teacher_id,a['class_id']))
            key=stable(source)
            db.execute('INSERT OR IGNORE INTO arrangements(id,class_id,course,code,teacher_candidate,weekday,first_period,last_period,weeks,room) VALUES (?,?,?,?,?,?,?,?,?,?)',(key,a['class_id'],a['course'],a['code'],teacher_id,a['weekday'],a['first_period'],a['last_period'],a['weeks'],a['room']))
            if key in correction_by_key:
                c=correction_by_key[key]
                old=db.execute('SELECT first_period,last_period FROM arrangements WHERE id=?',(key,)).fetchone()
                if tuple(old)!=tuple(c['after']):
                    if tuple(old)!=tuple(c['before']) or db.execute('SELECT COUNT(*) FROM verified_lessons WHERE arrangement=?',(key,)).fetchone()[0]:raise ValueError('Published or changed candidate cannot be normalized')
                    db.execute('UPDATE arrangements SET first_period=?,last_period=? WHERE id=?',(*c['after'],key))
                db.execute('INSERT OR IGNORE INTO candidate_corrections VALUES(?,?,?,?,?,?)',(key,*c['before'],*c['after'],json.dumps({'method':'cross-class exact teaching-group anchor','classes':c['anchor_classes']})))
        db.execute("INSERT OR IGNORE INTO staff_candidates VALUES (?,?,'counselor')",(stable('counselor','白荣'),'白荣'))
        db.executemany("INSERT OR IGNORE INTO candidate_scopes(candidate,class_id) VALUES (?,?)",[(stable('counselor','白荣'),i) for i in range(1,5)])
        db.execute("INSERT OR IGNORE INTO imports VALUES (?,'roster+timetables')",(digest,))

def apply_known_transfer(db):
    matches=db.execute("SELECT s.number FROM students s JOIN memberships m ON m.student=s.number WHERE m.class_id=2 AND s.name LIKE '柳%' AND s.number LIKE '%12'").fetchall()
    if len(matches)!=1:raise ValueError('Transfer clarification does not resolve exactly one student')
    with db:db.execute("UPDATE memberships SET status='transfer_out',destination=NULL,effective_date=NULL WHERE student=? AND class_id=2",matches[0])

def lesson_roster(db,account_id,lesson_id):
    # Account identity supplied by a trusted server session, never a display name.
    owner=db.execute('SELECT 1 FROM verified_lessons l JOIN verified_staff s ON s.id=l.staff_id WHERE l.id=? AND s.account_id=?',(lesson_id,account_id)).fetchone()
    if not owner:raise PermissionError('No verified lesson assignment')
    return db.execute("SELECT s.number,s.name FROM lesson_members lm JOIN students s ON s.number=lm.student JOIN memberships m ON m.student=lm.student AND m.class_id=lm.class_id WHERE lm.lesson=? AND m.status='active' ORDER BY s.number",(lesson_id,)).fetchall()

def week_set(value):
    weeks=set()
    for part in re.split('[,，]',value):
        bounds=list(map(int,part.split('-')))
        start,end=(bounds[0],bounds[-1])
        if not 1<=start<=end<=30:raise ValueError('Invalid weeks')
        weeks.update(range(start,end+1))
    return weeks

def overlap_candidates(arrangements):
    # These are review candidates, NEVER automatic enrollment or confirmed conflicts.
    pairs=[]
    for i,a in enumerate(arrangements):
        for j in range(i+1,len(arrangements)):
            b=arrangements[j]
            if a['class_id']==b['class_id'] and a['weekday']==b['weekday'] and max(a['first_period'],b['first_period'])<=min(a['last_period'],b['last_period']) and week_set(a['weeks']) & week_set(b['weeks']):pairs.append((i,j))
    return pairs

def summary(db):
    return dict(students=db.execute('SELECT COUNT(*) FROM students').fetchone()[0],active_by_class=dict(db.execute("SELECT class_id,COUNT(*) FROM memberships WHERE status='active' GROUP BY class_id")),arrangements=db.execute('SELECT COUNT(*) FROM arrangements').fetchone()[0],courses=db.execute('SELECT COUNT(DISTINCT course) FROM arrangements').fetchone()[0],teaching_codes=db.execute('SELECT COUNT(DISTINCT code) FROM arrangements').fetchone()[0],teacher_labels=db.execute("SELECT COUNT(*) FROM staff_candidates WHERE kind='teacher'").fetchone()[0],verified_lessons=db.execute('SELECT COUNT(*) FROM verified_lessons').fetchone()[0])

if __name__=='__main__':
    parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--sources',type=Path,required=True);parser.add_argument('--db',type=Path,required=True);args=parser.parse_args()
    try:
        files=[args.sources/'花名册-2025级物联网.xlsx']+[args.sources/f'25物联网工程(本){i}班(班级课表).xls' for i in range(1,5)]
        students=parse_roster(files[0]);arrangements=[a for i,p in enumerate(files[1:],1) for a in parse_timetable(p,i)]
        if len(students)!=124 or any(sum(s['class_id']==i for s in students)!=31 for i in range(1,5)):raise ValueError('Roster baseline mismatch')
        if sum(s['class_id']==2 and s['name'].startswith('柳') and s['number'].endswith('12') for s in students)!=1:raise ValueError('Transfer target is not unique')
        db=connect(args.db);import_records(db,students,arrangements,stable(*(hashlib.sha256(f.read_bytes()).hexdigest() for f in files)));apply_known_transfer(db)
        report=summary(db);report['overlap_review_pairs']=len(overlap_candidates(normalize_merged_periods(arrangements)[0]));report['arrangements_by_class']={i:sum(a['class_id']==i for a in arrangements) for i in range(1,5)}
        print(json.dumps(report,ensure_ascii=False));db.close()
    except Exception as e:
        # Never print source rows or raw exception payloads containing personal data.
        raise SystemExit('Private intake stopped: '+type(e).__name__+'; inspect parser and source locally') from None

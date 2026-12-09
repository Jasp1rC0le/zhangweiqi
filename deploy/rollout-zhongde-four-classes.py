#!/usr/bin/env python3
"""Publish the reviewed 2026–2027 term arrangements and bind eligible existing accounts.

Run on the database host. Preview is read-only. Apply requires that preview's fingerprint.
All student and staff identifiers stay on the database host.
"""
from __future__ import annotations

import argparse
from collections import defaultdict
from dataclasses import dataclass
from datetime import date, timedelta
import hashlib
import json
from queue import Queue
import re
import subprocess
import tempfile
from threading import Thread
import uuid


TERM = '2026–2027 第一学期'
FIRST_MONDAY = date(2026, 9, 7)
START = ('08:30', '09:20', '10:20', '11:10', '14:00', '14:50', '15:50', '16:40', '18:20', '19:10')
END = ('09:15', '10:05', '11:05', '11:55', '14:45', '15:35', '16:35', '17:25', '19:05', '19:55')
EVIDENCE = 'ZHONGDE_FOUR_CLASS_ROLLOUT'


def require(condition, message):
    if not condition:
        raise ValueError(message)


def compact(value):
    return json.dumps(value, ensure_ascii=False, separators=(',', ':'))


def fingerprint(value):
    return hashlib.sha256(compact(value).encode()).hexdigest()


def stable_id(value):
    return str(uuid.UUID(bytes=hashlib.md5(value.encode()).digest(), version=3))


def sql_value(value):
    if value is None:
        return 'NULL'
    if type(value) is int:
        return str(value)
    return "CONVERT(UNHEX('" + str(value).encode().hex() + "') USING utf8mb4)"


def sql_list(values):
    return ','.join(map(sql_value, values))


class Mysql:
    def __init__(self, executable, database, socket):
        command = [executable, '--protocol=socket', '-uroot', '--default-character-set=utf8mb4',
                   '--batch', '--raw', '--skip-column-names', '--unbuffered', database]
        if socket:
            command.insert(1, '--socket=' + socket)
        self.errors = tempfile.TemporaryFile()
        self.process = subprocess.Popen(command, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                                        stderr=self.errors, encoding='utf-8', bufsize=1)
        self.output = Queue()

        def read():
            for line in self.process.stdout:
                self.output.put(line.rstrip('\n'))
            self.output.put(None)

        Thread(target=read, daemon=True).start()

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self.process.stdin.close()
        try:
            self.process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        self.errors.close()

    def query(self, statement):
        marker = uuid.uuid4().hex
        self.process.stdin.write(statement.strip().rstrip(';') + f";\nSELECT '{marker}';\n")
        self.process.stdin.flush()
        result = []
        while True:
            line = self.output.get(timeout=24)
            if line == marker:
                return result
            if line is None:
                self.errors.seek(0)
                code = re.search(rb'ERROR (\d+)', self.errors.read(3000))
                raise RuntimeError('MySQL statement failed' + (f' ({code[1].decode()})' if code else ''))
            result.append(line)

    def rows(self, fields, relation):
        return [json.loads(line) for line in self.query(f'SELECT JSON_ARRAY({fields}) {relation}')]

    def count(self, relation):
        return int(self.query('SELECT COUNT(*) ' + relation)[0])

    def stage(self, table, columns, rows):
        self.query(f'CREATE TEMPORARY TABLE {table} ({columns}) ENGINE=InnoDB')
        for offset in range(0, len(rows), 250):
            values = ','.join('(' + sql_list(row) + ')' for row in rows[offset:offset + 250])
            self.query(f'INSERT INTO {table} VALUES ' + values)


@dataclass(frozen=True)
class Arrangement:
    id: str
    class_id: str
    name: str
    code: str
    teacher: str
    weekday: int
    first: int
    last: int
    weeks: str
    room: str
    state: str
    published: str | None
    profile: str
    fields_sha: str
    source_sha: str

    def group_key(self):
        return (self.code, self.name, self.profile, self.weekday, self.first, self.last, self.weeks, self.room)

    def week_numbers(self):
        require(re.fullmatch(r'\d{1,2}(?:-\d{1,2})?(?:[,，]\d{1,2}(?:-\d{1,2})?)*', self.weeks),
                'Invalid verified week notation')
        weeks = set()
        for segment in re.split('[,，]', self.weeks):
            parts = list(map(int, segment.split('-')))
            require(1 <= parts[0] <= parts[-1] <= 30, 'Invalid verified week range')
            weeks.update(range(parts[0], parts[-1] + 1))
        return sorted(weeks)


def school_scope(db):
    schools = db.rows('id', "FROM schools WHERE code='TSGUAS' AND status=1")
    require(len(schools) == 1, 'The Zhongde school must be unique and active')
    school = schools[0][0]
    admins = db.rows('id', f"FROM users WHERE school_id={school} AND status=1 AND role='ADMIN'")
    require(len(admins) == 1, 'A unique active school administrator is required for the audit')
    numbers = {stable_id(f'{school}:class:{n}'): n for n in range(1, 5)}
    classes = db.rows('id,name,college', f'FROM teaching_classes WHERE school_id={school} '
                     f'AND id IN ({sql_list(numbers)}) ORDER BY id')
    require(len(classes) == 4, 'The four reviewed administrative classes must exist')
    return school, admins[0][0], numbers, {row[0]: row[1:] for row in classes}


def source_data(db, school, numbers):
    scope = f"WHERE c.school_id={school} AND c.class_id IN ({sql_list(numbers)}) AND c.course NOT LIKE '%体育%'"
    source = db.rows('c.id,c.class_id,c.course,c.teaching_code,c.teacher_label,c.weekday,c.first_period,'
                     'c.last_period,c.weeks,c.room,c.status,c.published_course_id,z.teacher_candidate_id,'
                     'z.fields_sha256,z.source_sha256', f"""
        FROM teaching_intake_candidates c
        JOIN teaching_source_course_links z ON z.candidate_id=c.id AND z.school_id=c.school_id AND z.class_id=c.class_id
        JOIN teaching_source_courses k ON k.id=z.course_id AND k.school_id=z.school_id
             AND k.semester={sql_value(TERM)} AND k.name=c.course AND k.teaching_code=c.teaching_code
        JOIN teaching_intake_source_checks x ON x.candidate_id=c.id AND x.school_id=c.school_id
             AND x.fields_sha256=z.fields_sha256 AND x.source_sha256=z.source_sha256
        JOIN teaching_staff_candidates p ON p.id=z.teacher_candidate_id AND p.school_id=z.school_id
             AND p.kind='TEACHER' AND p.label=c.teacher_label
        {scope} ORDER BY c.id""")
    require(source and len(source) == db.count('FROM teaching_intake_candidates c ' + scope),
            'A non-sports arrangement lacks consistent verified source links')
    result = [Arrangement(*row) for row in source]
    for row in result:
        fields = [numbers[row.class_id], row.name, row.code, row.teacher, row.weekday,
                  row.first, row.last, row.weeks, row.room]
        require(fingerprint(fields) == row.fields_sha and re.fullmatch('[0-9a-f]{64}', row.source_sha),
                'A source arrangement differs from its checked fields')
        require(1 <= row.weekday <= 7 and 1 <= row.first <= row.last <= len(START),
                'A source arrangement has an unverified time')
    return result


def read_roster(db, school, numbers):
    rows = db.rows('s.id,s.class_id,s.user_id,u.id', f"""
        FROM teaching_intake_memberships m
        JOIN teaching_students s ON s.id=m.student_id AND s.school_id=m.school_id AND s.class_id=m.class_id
        LEFT JOIN teaching_student_lifecycle lc ON lc.student_id=s.id AND lc.school_id=s.school_id
        LEFT JOIN users u ON u.id=s.user_id AND u.school_id=s.school_id AND u.status=1
        WHERE m.school_id={school} AND m.status='active' AND m.class_id IN ({sql_list(numbers)})
          AND COALESCE(lc.status,'ACTIVE')='ACTIVE'
        ORDER BY s.id""")
    require(len(rows) == db.count(f"FROM teaching_intake_memberships WHERE school_id={school} "
                                 f"AND status='active' AND class_id IN ({sql_list(numbers)})"),
            'The active intake and student lifecycle disagree')
    require(len({row[0] for row in rows}) == len(rows) and all(row[2] == row[3] for row in rows),
            'The roster contains a duplicated member or unusable account binding')
    by_class = {c: [row[0] for row in rows if row[1] == c] for c in numbers}
    require(all(by_class.values()), 'A reviewed class has no active roster')
    return rows, by_class


def approved_bindings(db, school, numbers):
    candidates = db.rows('q.user_id,s.id', f"""
        FROM teaching_student_claims q
        JOIN users u ON u.id=q.user_id AND u.school_id=q.school_id AND u.status=1 AND u.role='STUDENT'
        JOIN teaching_students s ON s.school_id=q.school_id AND s.student_number=q.student_number AND s.user_id IS NULL
        JOIN teaching_intake_memberships m ON m.student_id=s.id AND m.school_id=s.school_id
             AND m.class_id=s.class_id AND m.status='active'
        LEFT JOIN users reviewer ON reviewer.id=q.reviewer_id AND reviewer.school_id=q.school_id
        WHERE q.school_id={school} AND q.status='APPROVED' AND s.class_id IN ({sql_list(numbers)})
          AND ((q.evidence_ref='SCHOOL_LOGIN_VERIFIED' AND q.reviewer_id=q.user_id)
               OR (reviewer.role='ADMIN' AND reviewer.status=1 AND q.reviewer_id<>q.user_id
                   AND LENGTH(TRIM(q.evidence_ref))>0))
          AND NOT EXISTS(SELECT 1 FROM teaching_students other WHERE other.school_id=s.school_id AND other.user_id=u.id)
          AND NOT EXISTS(SELECT 1 FROM teaching_binding_audit a WHERE a.school_id=s.school_id AND a.student_id=s.id
                         AND a.old_user_id IS NOT NULL AND a.new_user_id IS NULL)
          AND NOT EXISTS(SELECT 1 FROM teaching_student_claims other WHERE other.school_id=q.school_id
                         AND other.student_number=q.student_number AND other.status='APPROVED' AND other.user_id<>q.user_id)
        ORDER BY q.user_id""")
    require(len({row[1] for row in candidates}) == len(candidates), 'An approved identity is not unique')
    return candidates


def formal_metadata(db, school, numbers):
    courses = db.rows('c.id,p.candidate_id,c.class_id,c.teacher_id,c.name,c.semester,c.first_monday,c.weekday,'
                      'c.start_time,c.end_time,c.weeks_json,c.room,r.revision', f"""
        FROM teaching_source_publications p
        JOIN teaching_courses c ON c.id=p.course_id AND c.school_id=p.school_id AND c.class_id=p.class_id
        JOIN teaching_course_rosters r ON r.course_id=c.id AND r.school_id=c.school_id
        WHERE p.school_id={school} AND p.class_id IN ({sql_list(numbers)}) AND c.semester={sql_value(TERM)}
        ORDER BY c.id""")
    lessons = db.rows('id,course_id,class_id,starts_at,ends_at,revision,finalized,cancelled',
                      f'FROM teaching_lessons WHERE school_id={school} ORDER BY course_id,starts_at,id')
    members = db.rows('course_id,student_id,active',
                      f'FROM teaching_course_members WHERE school_id={school} ORDER BY course_id,student_id')
    verified = db.rows('r.candidate_id,r.teacher_id', f"""
        FROM teaching_intake_reviews r
        JOIN teaching_verified_staff v ON v.school_id=r.school_id AND v.user_id=r.teacher_id
             AND v.reviewer_id<>v.user_id AND LENGTH(TRIM(v.evidence_ref))>0
        JOIN teaching_identities i ON i.school_id=r.school_id AND i.user_id=r.teacher_id
             AND i.requested_role='TEACHER' AND i.status='APPROVED'
        JOIN users u ON u.id=r.teacher_id AND u.school_id=r.school_id AND u.status=1
        WHERE r.school_id={school} ORDER BY r.candidate_id""")
    return courses, lessons, members, verified


def draft_scopes(db, school, mapped):
    records = db.rows('p.user_id,p.teacher_candidate_id,p.class_id,p.class_scope_json,p.teaching_codes_json,'
                      'u.status,r.revision,r.consumed_at,r.expires_at>CURRENT_TIMESTAMP', f"""
        FROM teaching_pending_teacher_accounts p
        JOIN users u ON u.id=p.user_id AND u.school_id=p.school_id
        LEFT JOIN teaching_teacher_activation_requests r ON r.school_id=p.school_id AND r.user_id=p.user_id
        WHERE p.school_id={school} AND p.teaching_role='TEACHER' ORDER BY p.user_id""")
    changes = []
    for user, profile, anchor, old_json, code_json, active, revision, consumed, open_link in records:
        codes = set(json.loads(code_json))
        matches = [row for row, _, teacher in mapped if row.profile == profile and row.code in codes
                   and (teacher == user if active else teacher is None)]
        require(codes and {row.code for row in matches} == codes,
                'A prepared teacher account no longer matches its selected verified codes')
        wanted = sorted({row.class_id for row in matches})
        old = json.loads(old_json) if old_json else [anchor]
        require(set(old) <= set(wanted), 'A prepared teacher account has an unexpected prior class scope')
        if set(old) != set(wanted):
            require(not open_link or consumed is not None, 'An unconsumed activation is still open for an expanded scope')
            changes.append((user, wanted[0], compact(wanted), revision or 0))
    return records, changes


def plan(db):
    school, actor, numbers, classes = school_scope(db)
    sources = source_data(db, school, numbers)
    roster, by_class = read_roster(db, school, numbers)
    current, lessons, members, verified = formal_metadata(db, school, numbers)
    current_by_id = {row[0]: row for row in current}
    lessons_by_course, members_by_course = defaultdict(list), defaultdict(dict)
    for row in lessons:
        lessons_by_course[row[1]].append(row)
    for course, member, active in members:
        members_by_course[course][member] = bool(active)
    classes_by_student = {row[0]: row[1] for row in roster}
    groups = defaultdict(list)
    for row in sources:
        groups[row.group_key()].append(row)
    new_courses, new_lessons, scopes, aliases, added_members, changed_rosters, mapped = [], [], [], [], [], [], []
    published_ids = set()
    for rows in groups.values():
        rows.sort(key=lambda row: (numbers[row.class_id], row.id))
        group_classes = [row.class_id for row in rows]
        require(len(group_classes) == len(set(group_classes)), 'Duplicate arrangement within a source class')
        existing = {row.published for row in rows if row.published is not None}
        require(len(existing) <= 1, 'The same verified arrangement already has separate formal offerings')
        prior = current_by_id.get(next(iter(existing))) if existing else None
        require(not existing or prior is not None, 'A source publication points to an unexpected offering')
        anchor = next((row for row in rows if prior and row.id == prior[1]), rows[0])
        group_name = ' / '.join(classes[c][0] for c in group_classes)
        require(len(group_name) <= 100, 'A combined class label is too long')
        weeks = anchor.week_numbers()
        start, end = START[anchor.first - 1], END[anchor.last - 1]
        course = prior[0] if prior else stable_id(f'{school}:four-class-publication:{anchor.id}')
        teacher = prior[3] if prior else None
        require(course not in published_ids, 'One formal offering has different verified source arrangements')
        published_ids.add(course)
        if prior:
            require(prior[1] == anchor.id and prior[2] == anchor.class_id and prior[4:10] ==
                    [anchor.name, TERM, str(FIRST_MONDAY), anchor.weekday, start, end]
                    and json.loads(prior[10]) == weeks and prior[11] == anchor.room,
                    'A formal offering differs from its reviewed source')
            require(len(lessons_by_course[course]) == len(weeks), 'An existing offering has incomplete lesson coverage')
            require(teacher is None or [anchor.id, teacher] in verified,
                    'An existing assigned course lacks a verified teacher account')
        else:
            new_courses.append((course, anchor.id, anchor.class_id, anchor.name, anchor.weekday,
                                start, end, compact(weeks), anchor.room, group_name,
                                fingerprint([EVIDENCE, anchor.id, anchor.fields_sha])))
            for week in weeks:
                day = FIRST_MONDAY + timedelta(weeks=week - 1, days=anchor.weekday - 1)
                new_lessons.append((stable_id(f'{course}:{day}'), course, anchor.class_id,
                                    f'{day} {start}:00', f'{day} {end}:00'))
        captured = members_by_course[course]
        eligible = {student for c in group_classes for student in by_class[c]}
        require({student for student, active in captured.items() if active} <= eligible,
                'An existing course roster contains an out-of-scope active student')
        already_published_classes = {row.class_id for row in rows if row.published}
        require(all(student in captured for c in already_published_classes for student in by_class[c]),
                'An existing source roster is missing an active class member')
        newly_added = eligible - set(captured)
        if prior and newly_added:
            changed_rosters.append((course, group_name))
        added_members.extend((course, student) for student in sorted(newly_added))
        for student in sorted(student for student in eligible if captured.get(student, True)):
            clazz = classes_by_student[student]
            scopes.append((course, student, clazz, classes[clazz][1]))
        for row in rows:
            require(row.state == ('PUBLISHED' if row.published and teacher else 'PENDING'),
                    'A candidate has an unexpected publication state')
            if not row.published:
                aliases.append((row.id, course, teacher))
            mapped.append((row, course, teacher))
    require(set(current_by_id) <= published_ids, 'An existing source publication is missing from the reviewed plan')
    binding = approved_bindings(db, school, numbers)
    staff, draft_updates = draft_scopes(db, school, mapped)
    counts = {str(n): {'students': len(by_class[c]), 'arrangements': sum(row.class_id == c for row in sources),
                       'linked': sum(row[1] == c and row[2] is not None for row in roster),
                       'teacherReady': sum(row.class_id == c and teacher is not None for row, _, teacher in mapped)}
              for c, n in numbers.items()}
    digest = fingerprint([school, actor, list(classes.items()), [vars(row) for row in sources], roster,
                          current, lessons, members, verified, staff, binding])
    return {'school': school, 'actor': actor, 'digest': digest, 'counts': counts,
            'new_courses': new_courses, 'new_lessons': new_lessons, 'scopes': scopes,
            'aliases': aliases, 'new_members': added_members, 'rosters': changed_rosters,
            'bindings': binding, 'drafts': draft_updates, 'course_count': len(groups),
            'planned_lessons': sum(len(rows[0].week_numbers()) for rows in groups.values())}


def historical_marks(db, school):
    return db.rows('a.lesson_id,a.student_id,a.status,a.absence_periods', f"""
        FROM teaching_attendance a JOIN teaching_lessons l ON l.id=a.lesson_id
        WHERE l.school_id={school} AND (a.status<>'UNKNOWN' OR a.absence_periods IS NOT NULL)
        ORDER BY a.lesson_id,a.student_id""")


def apply(db, change):
    school, actor = change['school'], change['actor']
    evidence = sql_value(EVIDENCE)
    marked = historical_marks(db, school)
    audit_before = db.count(f'FROM teaching_attendance_audit WHERE school_id={school}')
    db.stage('rollout_courses', 'id VARCHAR(36) PRIMARY KEY,candidate_id VARCHAR(36),class_id VARCHAR(36),'
             'name VARCHAR(100),weekday INT,start_time VARCHAR(5),end_time VARCHAR(5),weeks_json TEXT,'
             'room VARCHAR(100),group_name VARCHAR(100),request_hash CHAR(64)', change['new_courses'])
    db.stage('rollout_lessons', 'id VARCHAR(36) PRIMARY KEY,course_id VARCHAR(36),class_id VARCHAR(36),'
             'starts_at DATETIME,ends_at DATETIME', change['new_lessons'])
    db.stage('rollout_added', 'course_id VARCHAR(36),student_id VARCHAR(36),PRIMARY KEY(course_id,student_id)',
             change['new_members'])
    db.stage('rollout_scope', 'course_id VARCHAR(36),student_id VARCHAR(36),class_id VARCHAR(36),'
             'college VARCHAR(100),PRIMARY KEY(course_id,student_id)', change['scopes'])
    db.stage('rollout_aliases', 'candidate_id VARCHAR(36) PRIMARY KEY,course_id VARCHAR(36),teacher_id BIGINT',
             change['aliases'])
    db.stage('rollout_rosters', 'course_id VARCHAR(36) PRIMARY KEY,group_name VARCHAR(100)', change['rosters'])
    db.stage('rollout_drafts', 'user_id BIGINT PRIMARY KEY,class_id VARCHAR(36),scope TEXT,activation_revision INT',
             change['drafts'])
    db.stage('rollout_bindings', 'user_id BIGINT PRIMARY KEY,student_id VARCHAR(36) UNIQUE', change['bindings'])

    db.query(f"""
        INSERT INTO teaching_courses (id,school_id,class_id,teacher_id,name,semester,first_monday,weekday,
                                      start_time,end_time,weeks_json,room,request_hash)
        SELECT id,{school},class_id,NULL,name,{sql_value(TERM)},{sql_value(FIRST_MONDAY)},weekday,
               start_time,end_time,weeks_json,room,request_hash FROM rollout_courses;
        INSERT INTO teaching_source_publications (candidate_id,school_id,course_id,class_id,evidence_ref,published_by)
        SELECT candidate_id,{school},id,class_id,{evidence},{actor} FROM rollout_courses;
        INSERT INTO teaching_course_rosters (course_id,school_id,group_name)
        SELECT id,{school},group_name FROM rollout_courses;
        INSERT INTO teaching_course_enrollment_modes (course_id,school_id,mode)
        SELECT id,{school},'EXPLICIT' FROM rollout_courses;
        INSERT INTO teaching_lessons (id,school_id,course_id,class_id,starts_at,ends_at)
        SELECT id,{school},course_id,class_id,starts_at,ends_at FROM rollout_lessons;
        INSERT INTO teaching_course_members (course_id,student_id,school_id)
        SELECT course_id,student_id,{school} FROM rollout_added;
        UPDATE teaching_course_rosters r JOIN rollout_rosters x ON x.course_id=r.course_id
        SET r.group_name=x.group_name,r.revision=r.revision+1 WHERE r.school_id={school};
        INSERT INTO teaching_enrollment_audit (id,school_id,course_id,student_id,actor_id,action,reason,revision,recorded_at)
        SELECT UUID(),{school},a.course_id,a.student_id,{actor},IF(c.id IS NULL,'ADD','CREATE'),
               {evidence},r.revision,CURRENT_TIMESTAMP
        FROM rollout_added a JOIN teaching_course_rosters r ON r.course_id=a.course_id
        LEFT JOIN rollout_courses c ON c.id=a.course_id;
        CREATE TEMPORARY TABLE rollout_attendance ENGINE=InnoDB AS
        SELECT l.id AS lesson_id,x.student_id,x.class_id,x.college
        FROM rollout_scope x JOIN teaching_lessons l ON l.course_id=x.course_id AND l.school_id={school}
        LEFT JOIN teaching_attendance a ON a.lesson_id=l.id AND a.student_id=x.student_id
        WHERE a.lesson_id IS NULL;
        INSERT INTO teaching_attendance (lesson_id,student_id,student_number,student_name,status)
        SELECT x.lesson_id,s.id,s.student_number,s.name,'UNKNOWN'
        FROM rollout_attendance x JOIN teaching_students s ON s.id=x.student_id AND s.school_id={school};
        INSERT INTO teaching_attendance_scopes (lesson_id,student_id,school_id,admin_class_id,college,source)
        SELECT lesson_id,student_id,{school},class_id,college,{evidence} FROM rollout_attendance;
        UPDATE teaching_lessons l JOIN (SELECT DISTINCT lesson_id FROM rollout_attendance) x ON x.lesson_id=l.id
        LEFT JOIN rollout_lessons fresh ON fresh.id=l.id
        SET l.revision=l.revision+1 WHERE l.school_id={school} AND fresh.id IS NULL;
        UPDATE teaching_intake_candidates c JOIN rollout_aliases x ON x.candidate_id=c.id
        SET c.published_course_id=x.course_id,c.status=IF(x.teacher_id IS NULL,'PENDING','PUBLISHED')
        WHERE c.school_id={school} AND c.published_course_id IS NULL;
        INSERT INTO teaching_intake_reviews (candidate_id,school_id,reviewer_id,teacher_id,evidence_ref,reviewed_at)
        SELECT candidate_id,{school},{actor},teacher_id,{evidence},CURRENT_TIMESTAMP
        FROM rollout_aliases WHERE teacher_id IS NOT NULL;
        UPDATE teaching_pending_teacher_accounts p JOIN rollout_drafts x ON x.user_id=p.user_id
        SET p.class_id=x.class_id,p.class_scope_json=x.scope WHERE p.school_id={school} AND p.teaching_role='TEACHER';
        INSERT INTO teaching_teacher_activation_audit
        SELECT UUID(),{school},user_id,{actor},'RECONCILE_SCOPE',activation_revision,{evidence},CURRENT_TIMESTAMP
        FROM rollout_drafts;
        UPDATE teaching_students s JOIN rollout_bindings x ON x.student_id=s.id
        SET s.user_id=x.user_id WHERE s.school_id={school} AND s.user_id IS NULL;
        INSERT INTO teaching_binding_audit (id,school_id,student_id,actor_id,old_user_id,new_user_id,recorded_at)
        SELECT UUID(),{school},x.student_id,{actor},NULL,x.user_id,CURRENT_TIMESTAMP
        FROM rollout_bindings x JOIN teaching_students s ON s.id=x.student_id AND s.user_id=x.user_id
        """)
    mismatched = db.count(f"""
        FROM rollout_scope x JOIN teaching_lessons l ON l.course_id=x.course_id AND l.school_id={school}
        LEFT JOIN teaching_attendance_scopes s ON s.lesson_id=l.id AND s.student_id=x.student_id
        WHERE s.lesson_id IS NULL OR s.school_id<>{school} OR s.admin_class_id<>x.class_id OR s.withdrawn=TRUE
        """)
    require(mismatched == 0, 'The applied lesson rosters do not match the reviewed students and classes')
    require(marked == historical_marks(db, school)
            and audit_before == db.count(f'FROM teaching_attendance_audit WHERE school_id={school}'),
            'Prior attendance marks or audit entries changed')
    after = plan(db)
    require(all(not after[k] for k in ('new_courses', 'new_lessons', 'aliases', 'new_members', 'rosters', 'bindings', 'drafts')),
            'A second plan still proposes publication changes')
    return {
        'classes': after['counts'],
        'newRosterSnapshots': db.count('FROM rollout_attendance'),
        'preservedMarkedRows': len(marked),
        'preservedAttendanceAuditRows': audit_before,
    }


def assert_no_schedule_overlaps(scopes, lessons, existing_members, new_lessons):
    students = {student for _, student, _, _ in scopes}
    memberships = {(course, student) for course, student, _, _ in scopes}
    memberships.update((course, student) for course, student, active in existing_members if active and student in students)
    by_course = defaultdict(list)
    for _, course, _, start, end, _, _, cancelled in lessons:
        if not cancelled:
            by_course[course].append((start, end))
    for _, course, _, start, end in new_lessons:
        by_course[course].append((start, end))
    schedules = defaultdict(list)
    for course, student in memberships:
        schedules[student].extend(by_course[course])
    for appointments in schedules.values():
        appointments.sort()
        require(all(first[1] <= second[0] for first, second in zip(appointments, appointments[1:])),
                'The projected roster would give a student overlapping lessons')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--database', default='campus_ai')
    parser.add_argument('--mysql', default='mysql')
    parser.add_argument('--socket')
    parser.add_argument('--apply', metavar='PREVIEW_SHA256')
    args = parser.parse_args()
    require(re.fullmatch('[A-Za-z0-9_]{1,64}', args.database), 'Invalid database name')
    with Mysql(args.mysql, args.database, args.socket) as db:
        db.query("SET SESSION time_zone='+08:00'; SET SESSION innodb_lock_wait_timeout=5; "
                 'SET SESSION MAX_EXECUTION_TIME=12000')
        if args.apply:
            db.query('START TRANSACTION')
            school, _, _, _ = school_scope(db)
            db.query(f"SELECT id FROM users WHERE school_id={school} AND role='ADMIN' ORDER BY id FOR UPDATE")
            db.query(f'SELECT id FROM teaching_lessons WHERE school_id={school} ORDER BY id FOR UPDATE')
        else:
            db.query('START TRANSACTION WITH CONSISTENT SNAPSHOT, READ ONLY')
        change = plan(db)
        _, lessons, members, _ = formal_metadata(db, change['school'], school_scope(db)[2])
        assert_no_schedule_overlaps(change['scopes'], lessons, members, change['new_lessons'])
        report = {'mode': 'preview', 'sha256': change['digest'], 'classes': change['counts'],
                  'formalOfferings': change['course_count'], 'formalLessons': change['planned_lessons'],
                  'newOfferings': len(change['new_courses']), 'newLessons': len(change['new_lessons']),
                  'newClassArrangements': len(change['aliases']), 'newCourseMemberships': len(change['new_members']),
                  'studentAccountsToLink': len(change['bindings']), 'teacherScopesToUpdate': len(change['drafts'])}
        if args.apply:
            require(args.apply == change['digest'], 'The live source or roster changed after preview')
            report.update(apply(db, change))
            db.query('COMMIT')
            report['mode'] = 'applied'
        else:
            db.query('ROLLBACK')
        print(json.dumps(report, ensure_ascii=False))


if __name__ == '__main__':
    try:
        main()
    except (ValueError, RuntimeError) as error:
        raise SystemExit(str(error)) from None

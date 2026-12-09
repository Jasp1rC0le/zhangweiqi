"""Forward-only split of untouched Zhongde lessons. Called under deployment lock with app stopped.
The caller supplies a local, privileged MySQL runner; this module reads no credentials.
No historical marks, approvals, or attendance audit records may be changed.
"""
import hashlib
import json
import re
import uuid

ZONE_SQL = "SET time_zone='+08:00';"
SPANS = {('08:30','11:55'):[('08:30','10:05'),('10:20','11:55')],
         ('14:00','17:25'):[('14:00','15:35'),('15:50','17:25')],
         ('18:20','21:25'):[('18:20','19:55'),('20:00','21:25')]}

def literal(value):
    return '_utf8mb4 0x'+str(value).encode().hex()

def segment_id(parent,index):
    return str(uuid.UUID(bytes=hashlib.md5((parent+':segment:'+str(index)).encode()).digest(),version=3))

def inspect(mysql):
    query=ZONE_SQL+"""SELECT JSON_OBJECT('id',l.id,'start',DATE_FORMAT(l.starts_at,'%Y-%m-%d %H:%i:%s'),
      'end',DATE_FORMAT(l.ends_at,'%Y-%m-%d %H:%i:%s'),'revision',l.revision,'finalized',l.finalized,
      'marked',(SELECT COUNT(*) FROM teaching_attendance a WHERE a.lesson_id=l.id AND (a.status<>'UNKNOWN' OR a.absence_periods IS NOT NULL)),
      'requests',(SELECT COUNT(*) FROM teaching_attendance_requests r WHERE r.lesson_id=l.id),
      'audit',(SELECT COUNT(*) FROM teaching_attendance_audit a WHERE a.lesson_id=l.id))
      FROM teaching_lessons l WHERE school_id=1 AND cancelled=FALSE AND starts_at>NOW()+INTERVAL 5 MINUTE
      AND NOT EXISTS(SELECT 1 FROM teaching_roll_call_segments s WHERE s.lesson_id=l.id)
      ORDER BY l.course_id,l.starts_at,l.id;"""
    plan=[]
    for line in mysql(query).splitlines():
        row=json.loads(line);spans=SPANS.get((row['start'][11:16],row['end'][11:16]))
        if not spans:continue
        assert row['start'][:10]==row['end'][:10] and re.fullmatch(r'[a-f0-9-]{36}',row['id'])
        if any(row[k] for k in ('marked','requests','audit','finalized')):
            raise ValueError('Future split requires review: recorded or requested lesson '+row['id'])
        row['segments']=[{'id':row['id'] if i==0 else segment_id(row['id'],i),
                          'start':row['start'][:11]+a+':00','end':row['start'][:11]+b+':00'} for i,(a,b) in enumerate(spans)]
        plan.append(row)
    assert len(plan)<=500,'Split exceeds bounded release batch'
    return plan

def transaction(plan,operation,authorization):
    assert re.fullmatch(r'[a-zA-Z0-9_-]{1,100}',operation) and len(authorization)<=300 and authorization
    document=json.dumps(plan,ensure_ascii=False,sort_keys=True,separators=(',',':'))
    digest=hashlib.sha256(document.encode()).hexdigest()
    sql=[ZONE_SQL,"SET SESSION innodb_lock_wait_timeout=5;START TRANSACTION;",
         "CREATE TEMPORARY TABLE split_guard(id INT PRIMARY KEY);INSERT INTO split_guard VALUES(1);",
         "INSERT INTO split_guard SELECT 1 WHERE EXISTS(SELECT 1 FROM teaching_roll_call_split_audit WHERE operation_id="+literal(operation)+");"]
    for row in plan:
        parent=literal(row['id']);first=row['segments'][0];second=row['segments'][1]
        sql += ["SELECT id FROM teaching_lessons WHERE id="+parent+" FOR UPDATE;",
                "INSERT INTO split_guard SELECT 1 WHERE (SELECT COUNT(*) FROM teaching_lessons WHERE id="+parent+" AND school_id=1 AND cancelled=FALSE AND finalized=FALSE AND revision="+str(row['revision'])+" AND starts_at="+literal(row['start'])+" AND ends_at="+literal(row['end'])+" AND starts_at>NOW()+INTERVAL 5 MINUTE)<>1;",
                "INSERT INTO split_guard SELECT 1 WHERE EXISTS(SELECT 1 FROM teaching_attendance WHERE lesson_id="+parent+" AND (status<>'UNKNOWN' OR absence_periods IS NOT NULL)) OR EXISTS(SELECT 1 FROM teaching_attendance_requests WHERE lesson_id="+parent+") OR EXISTS(SELECT 1 FROM teaching_attendance_audit WHERE lesson_id="+parent+");",
                "UPDATE teaching_lessons SET ends_at="+literal(first['end'])+",revision=revision+1 WHERE id="+parent+";",
                "INSERT INTO teaching_lessons(id,school_id,course_id,class_id,starts_at,ends_at) SELECT "+literal(second['id'])+",school_id,course_id,class_id,"+literal(second['start'])+","+literal(second['end'])+" FROM teaching_lessons WHERE id="+parent+";",
                "INSERT INTO teaching_attendance(lesson_id,student_id,student_number,student_name,status) SELECT "+literal(second['id'])+",student_id,student_number,student_name,'UNKNOWN' FROM teaching_attendance WHERE lesson_id="+parent+";",
                "INSERT INTO teaching_attendance_scopes(lesson_id,student_id,school_id,admin_class_id,college,withdrawn,source,captured_at) SELECT "+literal(second['id'])+",student_id,school_id,admin_class_id,college,withdrawn,source,captured_at FROM teaching_attendance_scopes WHERE lesson_id="+parent+";"]
        for i,item in enumerate(row['segments']):
            sql.append("INSERT INTO teaching_roll_call_segments(lesson_id,parent_id,school_id,original_start,original_end,segment_index) VALUES("+literal(item['id'])+","+parent+",1,"+literal(row['start'])+","+literal(row['end'])+","+str(i)+");")
        sql.append("INSERT INTO split_guard SELECT 1 WHERE (SELECT COUNT(*) FROM teaching_attendance WHERE lesson_id="+parent+")<>(SELECT COUNT(*) FROM teaching_attendance WHERE lesson_id="+literal(second['id'])+") OR (SELECT COUNT(*) FROM teaching_attendance_scopes WHERE lesson_id="+parent+")<>(SELECT COUNT(*) FROM teaching_attendance_scopes WHERE lesson_id="+literal(second['id'])+");")
    sql += ["INSERT INTO teaching_roll_call_split_audit(operation_id,manifest_sha256,original_lessons,added_lessons,authorization_ref,manifest_json) VALUES("+literal(operation)+","+literal(digest)+","+str(len(plan))+","+str(len(plan))+","+literal(authorization)+","+literal(document)+");","COMMIT;"]
    return '\n'.join(sql),digest

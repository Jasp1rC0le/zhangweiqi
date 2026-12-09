"""Fresh synthetic MySQL schema, migration replay and dump/restore. Never school data."""
from pathlib import Path
import os,subprocess,uuid,json,xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[2];out=root/'.local/qa';out.mkdir(parents=True,exist_ok=True)
c=next(c for c in ET.parse('/Users/zhangweiqi/Desktop/Git/campus-ai/.idea/workspace.xml').findall('.//configuration') if c.get('name')=='CampusAiApplication');e={x.get('name'):x.get('value') for x in c.findall('.//env')};assert e.get('DB_HOST','127.0.0.1') in ('127.0.0.1','localhost');env=os.environ.copy();env['MYSQL_PWD']=e.get('DB_PASSWORD','');args=['--host=127.0.0.1','--port='+e.get('DB_PORT','3306'),'--user='+e.get('DB_USERNAME','root')]
def sql(text,schema=None):
 p=subprocess.run(['/usr/local/mysql/bin/mysql',*args,'--batch','--skip-column-names',*([schema] if schema else [])],input=text,text=True,capture_output=True,env=env,timeout=40)
 if p.returncode:raise RuntimeError(p.stderr[:500])
 return p.stdout
name='zhongde_migration_'+uuid.uuid4().hex[:12];restore=name+'_restore';sql('CREATE DATABASE `'+name+'` CHARACTER SET utf8mb4; CREATE DATABASE `'+restore+'` CHARACTER SET utf8mb4;')
files=['2026-10-14-teaching-attendance.sql','2026-10-15-teaching-identities.sql','2026-10-15-teaching-rosters.sql','2026-10-15-teaching-lifecycle.sql','2026-10-15-teaching-capacity-indexes.sql','2026-10-17-teaching-reenrollment.sql','2026-10-17-teaching-course-mode-reviews.sql','2026-10-17-teaching-evidence-index.sql','2026-10-17-teaching-management-audit-index.sql','2026-10-17-teaching-roster-query-index.sql','2026-10-17-teaching-responsibilities.sql','2026-10-18-teaching-lesson-changes.sql','2026-11-03-zhongde-intake.sql','2026-11-03-zhongde-selection.sql','2026-11-03-zhongde-corrections.sql']
sql('CREATE TABLE users(id BIGINT PRIMARY KEY); INSERT INTO users VALUES(100);',name)
for f in files:sql((root/'deploy/migrations'/f).read_text(),name)
for f in files[-3:]:sql((root/'deploy/migrations'/f).read_text(),name)
p=subprocess.run(['/usr/local/mysql/bin/mysqldump',*args,'--single-transaction','--no-tablespaces','--set-gtid-purged=OFF',name],env=env,capture_output=True,timeout=40);assert p.returncode==0
sql(p.stdout.decode(),restore)
count=lambda s:sql('SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE(); SELECT COUNT(*) FROM users;',s)
assert count(name)==count(restore)
(out/'corrections-migration-restore.json').write_text(json.dumps({'syntheticOnly':True,'schemas':[name,restore],'migrations':files,'newMigrationsIdempotent':True,'dumpRestoreEqual':True,'tableAndSyntheticUserCounts':count(name).splitlines()},indent=2));print('Synthetic migration and restore verified')

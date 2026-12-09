"""Run only synthetic Zhongde schemas against the existing loopback MySQL installation."""
from pathlib import Path
import os,subprocess,xml.etree.ElementTree as ET
root=Path(__file__).resolve().parents[2]
source=Path('/Users/zhangweiqi/Desktop/Git/campus-ai/.idea/workspace.xml')
config=next(c for c in ET.parse(source).findall('.//configuration') if c.get('name')=='CampusAiApplication')
env={e.get('name'):e.get('value') for e in config.findall('.//env')}
assert env.get('DB_HOST','127.0.0.1') in ('127.0.0.1','localhost')
runenv=os.environ.copy();runenv.update(ZHONGDE_MYSQL='true',ZHONGDE_MYSQL_PORT=env.get('DB_PORT','3306'),ZHONGDE_MYSQL_USER=env.get('DB_USERNAME','root'),ZHONGDE_MYSQL_PASSWORD=env.get('DB_PASSWORD',''))
result=subprocess.run(['mvn','-q','-o','-Dtest=TeachingIntakeHttpTest','-DargLine=-Djava.awt.headless=true -javaagent:/Users/zhangweiqi/mvn_repo/org/mockito/mockito-core/5.23.0/mockito-core-5.23.0.jar','test'],cwd=root/'campus-ai-server',env=runenv,timeout=180)
raise SystemExit(result.returncode)

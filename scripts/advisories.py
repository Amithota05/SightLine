"""Check packaged Maven versions with OSV. Run after mvn package dependency:build-classpath -Dmdep.outputFile=target/cp.txt"""
from pathlib import Path
import json, os, urllib.request, zipfile
jar=zipfile.ZipFile('target/sightline.jar')
paths=Path('target/cp.txt').read_text().strip().split(os.pathsep)
queries=[]
for path in paths:
    if 'BOOT-INF/lib/'+Path(path).name not in jar.namelist():
        continue
    parts=Path(path).as_posix().split('/repository/')[-1].split('/')
    queries.append(dict(package=dict(ecosystem="Maven",name='.'.join(parts[:-3])+':'+parts[-3]),version=parts[-2]))
req=urllib.request.Request('https://api.osv.dev/v1/querybatch',json.dumps(dict(queries=queries)).encode(),{'Content-Type':'application/json'})
with urllib.request.urlopen(req,timeout=45) as response:
    result=json.load(response)['results']
assert len(queries)==len(result) and queries
hits=0
for q,r in zip(queries,result):
    for item in r.get('vulns',[]):
        hits+=1
        print(q['package']['name'],q['version'],item['id'])
print('Maven packages checked',len(queries),'advisory matches',hits)
raise SystemExit(1 if hits else 0)

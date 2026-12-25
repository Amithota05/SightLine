"""Check packaged Maven versions with OSV. Run after mvn package dependency:build-classpath -Dmdep.outputFile=target/cp.txt"""
from pathlib import Path
import json, os, re, urllib.request, zipfile
jar=zipfile.ZipFile('target/sightline.jar')
paths=Path('target/cp.txt').read_text().strip().split(os.pathsep)
queries=[]
remaining={Path(f).name for f in jar.namelist() if f.startswith("BOOT-INF/lib/") and f.endswith(".jar")}
for path in paths:
    if 'BOOT-INF/lib/'+Path(path).name not in jar.namelist():
        continue
    remaining.discard(Path(path).name)
    parts=Path(path).as_posix().split('/repository/')[-1].split('/')
    queries.append(dict(package=dict(ecosystem="Maven",name='.'.join(parts[:-3])+':'+parts[-3]),version=parts[-2]))
# Boot adds this tool during packaging, after Maven resolves the application classpath.
for name in remaining:
    match=re.fullmatch(r"spring-boot-jarmode-tools-(.+)\.jar",name)
    if not match:
        raise SystemExit("Missing Maven coordinates for "+name)
    queries.append(dict(package=dict(ecosystem="Maven",name="org.springframework.boot:spring-boot-jarmode-tools"),version=match[1]))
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

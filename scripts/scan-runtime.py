#!/usr/bin/env python3
"""Scan only the runtime JAR coordinates actually packaged, never source or secrets."""
import hashlib
import json
import os
from pathlib import Path
import sys
import urllib.request
import zipfile

if len(sys.argv) != 2:
    raise SystemExit("usage: scan-runtime.py path/to/spring-boot.jar")
jar = Path(sys.argv[1])
repo = Path(os.environ.get("MAVEN_REPO_LOCAL", str(Path.home() / ".m2/repository")))
with zipfile.ZipFile(jar) as archive:
    libs = {Path(n).name: hashlib.sha256(archive.read(n)).digest()
            for n in archive.namelist() if n.startswith("BOOT-INF/lib/") and n.endswith(".jar")}
assert libs, "not a packaged Spring Boot runtime"
index = {}
for root, dirs, files in os.walk(repo):
    for f in files:
        if f not in libs:
            continue
        path = Path(root) / f
        if hashlib.sha256(path.read_bytes()).digest() != libs[f]:
            continue
        parts = path.relative_to(repo).parts
        if len(parts) >= 4:
            index.setdefault(f, set()).add((".".join(parts[:-3])+":"+parts[-3], parts[-2]))
# Boot embeds the jarmode helper inside its loader-tools artifact instead of
# resolving it as a stand-alone runtime dependency. Verify nested bytes.
for f in libs:
    prefix="spring-boot-jarmode-tools-"
    if f.startswith(prefix) and f not in index:
        version=f[len(prefix):-4]
        loader=repo/"org/springframework/boot/spring-boot-loader-tools"/version/f"spring-boot-loader-tools-{version}.jar"
        if loader.is_file():
            with zipfile.ZipFile(loader) as z:
                try: nested=z.read("META-INF/jarmode/spring-boot-jarmode-tools.jar")
                except KeyError: continue
                if hashlib.sha256(nested).digest()==libs[f]:
                    index[f]={("org.springframework.boot:spring-boot-jarmode-tools",version)}
missing = sorted(f for f in libs if len(index.get(f, [])) != 1)
if missing:
    raise SystemExit("Cannot identify all packaged components: "+", ".join(missing))
coords = sorted(next(iter(index[f])) for f in libs)
payload = {"queries":[{"package":{"ecosystem":"Maven","name":n},"version":v} for n,v in coords]}
request = urllib.request.Request("https://api.osv.dev/v1/querybatch",
    data=json.dumps(payload).encode(),headers={"Content-Type":"application/json","User-Agent":"ReviewPilot-runtime-check"})
with urllib.request.urlopen(request,timeout=60) as result:
    findings=json.load(result)["results"]
if len(findings)!=len(coords):
    raise SystemExit("Incomplete vulnerability response")
hits=0
for (name, version), result in zip(coords, findings):
    ids=sorted(v["id"] for v in result.get("vulns", []))
    if ids:
        hits+=1
        print(f"{name}:{version}: {', '.join(ids)}")
print(f"Identified {len(coords)}/{len(libs)} packaged components, {hits} component(s) with OSV matches")
sys.exit(1 if hits else 0)

import os,re,json,hashlib,tempfile,subprocess,shutil,fcntl
from pathlib import Path
root=Path(__file__).resolve().parents[1]
source=(root/"app/src/main/java/com/termux/app/FluxPackageExecution.java").read_text()
script=json.loads(re.search(r"private static final String SCRIPT=(.+);",source).group(1))
with tempfile.TemporaryDirectory(prefix="flux-package-qa-") as directory:
 p=Path(directory); b=p/"bin"; b.mkdir(); (p/"tmp").mkdir(); log=p/"calls"; plan=p/"plan"
 for n in ("flock","sha256sum"):
  path=shutil.which(n); assert path; (b/n).symlink_to(path)
 fake="""#!/bin/sh
printf '%s %s\\n' "${0##*/}" "$*" >> "$QA_LOG"
case " $* " in *" -s "*) cat "$QA_PLAN"; exit "$QA_SIM";; esac
exit "$QA_RC"
"""
 for n in ("apt-get","dpkg"):
  f=b/n; f.write_text(fake); f.chmod(0o700)
 def run(mode,name,text,expected=None,sim=0,rc=0):
  log.write_text(""); plan.write_text(text+"\n")
  env=dict(os.environ,PREFIX=str(p),QA_LOG=str(log),QA_PLAN=str(plan),QA_SIM=str(sim),QA_RC=str(rc))
  digest=hashlib.sha256(text.encode()).hexdigest() if expected is None else expected
  r=subprocess.run(["sh","-c",script,"flux-package",mode,name,digest],env=env,capture_output=True,text=True,timeout=10)
  return r.returncode,log.read_text().splitlines()
 r,c=run("install","python","Inst python (3.12)"); assert r==0 and len(c)==2 and "--no-remove" in c[1] and "AllowUnauthenticated=false" in c[1]; print("INSTALL: PASS")
 r,c=run("remove","nano","Remv nano [1]"); assert r==0 and len(c)==2 and c[1].startswith("dpkg ") and "--no-force-depends" in c[1]; print("REMOVAL: PASS")
 r,c=run("upgrade","","Inst python (3.13)"); assert r==0 and len(c)==2 and "--no-remove" in c[1]; print("UPGRADE: PASS")
 r,c=run("update","",""); assert r==0 and len(c)==1 and "AllowInsecureRepositories=false" in c[0] and c[0].endswith(" update"); print("INDEX REFRESH: PASS")
 r,c=run("install","python","Changed plan",expected="0"*64); assert r!=0 and len(c)==1; print("CHANGED PLAN: PASS")
 r,c=run("remove","nano","Remv nano [1]",sim=100); assert r==100 and len(c)==1; print("SIMULATION ERROR: PASS")
 r,c=run("install","python","Inst python (3.12)",rc=100); assert r==100 and len(c)==2; print("EXIT CODE: PASS")
 with (p/"tmp/flux-package-manager.lock").open("a") as lock:
  fcntl.flock(lock,fcntl.LOCK_EX|fcntl.LOCK_NB); r,c=run("update","",""); assert r!=0 and not c; print("CONCURRENT OPERATION: PASS")
 r,c=run("purge","nano",""); assert r!=0 and not c; print("UNKNOWN OPERATION: PASS")
 print("ISOLATED SHELL EXECUTION QA: 9/9 PASS")

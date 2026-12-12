import os,resource,subprocess
from pathlib import Path
p=Path(__file__).resolve().parent
with (p/'results/jvm.log').open('w') as f:
 r=subprocess.run([Path(os.environ['S1_TOOLS_ROOT'])/'jdk-21/bin/java','-cp',f'{p}/android-classes:{p}/deps/bcprov-jdk18on-1.87.jar','s1a.Probe'],stdout=f,stderr=subprocess.STDOUT)
(p/'results/jvm-memory.log').write_text(f'ru_maxrss_kib={resource.getrusage(resource.RUSAGE_CHILDREN).ru_maxrss}\n')
raise SystemExit(r.returncode)

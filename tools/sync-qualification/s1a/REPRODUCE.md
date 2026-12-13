# OpenMetronome S1a qualification probe

Standalone qualification only. No network permissions, service or production integration.
Set `S1_TOOLS_ROOT` to a directory containing `android-sdk` and `jdk-21`.
Download the pinned Maven JAR and SHA-256 from the URLs in the report, plus
`JPAKEPrimeOrderGroups.java` at tag `r1rv87` from the BC source repository into `deps/`.
Verify the JAR checksum before invoking Java. `python3 oracle.py` regenerates
`vectors.txt`; the identical values are embedded in `src/s1a/Vectors.java`.
Create `results/` for the runner output. `bash build.sh` builds four probe APKs with a disposable signing key.
Run `python3 run-jvm.py` after compilation. The Android runner expects the explicitly
named isolated AVDs and ADB server configured in `run-android.sh`. APKs and all
data are synthetic. Do not copy the disposable signing key into a repository.

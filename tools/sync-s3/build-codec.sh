#!/bin/bash
set -euo pipefail
tool=$(cd "$(dirname "$0")" && pwd)
repo=$(cd "$tool/../.." && pwd)
: "${S3_JAVA:?path to java}" "${S3_KOTLIN_CP:?classpath of Kotlin compiler and dependencies}" "${S3_STDLIB:?path to kotlin-stdlib.jar}" "${S3_BUILD:?private output directory}"
mkdir -p "$S3_BUILD"
data="$repo/app/src/main/kotlin/org/openmetronome/data"
model="$repo/app/src/main/kotlin/org/openmetronome/domain/model"
python3 - "$data/PracticeDatabase.kt" "$S3_BUILD/Preset.kt" <<'PY'
from pathlib import Path
import re,sys
source=Path(sys.argv[1]).read_text()
match=re.search(r'^@Entity\(tableName = "presets"\)\ndata class Preset\([^\n]+\)\n', source, re.M)
if not match:
    raise SystemExit("Review current Preset entity before extracting it")
Path(sys.argv[2]).write_text("package org.openmetronome.data\nimport androidx.room.*\n"+match[0])
PY
cat > "$S3_BUILD/RoomAnnotations.kt" <<'KOTLIN'
package androidx.room
annotation class Entity(val tableName: String)
annotation class PrimaryKey
KOTLIN
"$S3_JAVA" -cp "$S3_KOTLIN_CP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
 -no-stdlib -no-reflect -jvm-target 17 -classpath "$S3_STDLIB" -d "$S3_BUILD/codec.jar" \
 "$model"/{MetronomeConfig,SilenceConfig,SoundConfig,Tempo,TempoPercent,TimeSignature,TrainingConfig}.kt \
 "$data/ConfigCodec.kt" "$S3_BUILD"/{Preset,RoomAnnotations}.kt "$tool/kotlin/PresetCodecProbe.kt"

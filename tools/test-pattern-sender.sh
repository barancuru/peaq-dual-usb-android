#!/bin/bash
# Compiles tools/pattern-sender (sources + tests) and runs the tests that need no private asset (0.74, used by CI).
# Encoder tests (TileEncoderTest, SparseModelTest, ...) need the private video tables: run them by hand.
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
PJAR=${1:-$HOME/.local/share/android/sdk/platforms/android-37.0/android.jar}
OUT=$(mktemp -d); trap 'rm -rf "$OUT"' EXIT
javac -nowarn -encoding UTF-8 -source 8 -target 8 -Xlint:-options -cp "$PJAR:$(ls "$ROOT"/tools/pattern-sender/libs/*.jar | tr '\n' :)" -d "$OUT" \
  $(find "$ROOT/tools/pattern-sender/src" -name '*.java') "$ROOT"/tools/pattern-sender/*Test.java
for t in BulkWriterTest DctTest DualStreamRunnerTest EdidProbeTest EndpointStateTest FrameDeltaTest FrameMappingTest \
         FramePixelsTest KeepAliveTest LiveStreamRunnerTest StreamPlanTest VideoSetupTest WorkspaceCursorTest WorkspaceUsbTargetsTest; do
  java -ea -cp "$OUT:$PJAR" "tr.curu.peaqsender.$t"
done

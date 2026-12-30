#!/bin/bash
# Copies the SFU protos the voice-webrtc module's SFU client is generated from (Wire) out of a
# stream-video-android clone, gives each a java_package under
# io.getstream.agents.android.voice.internal.sfu.proto, so the generated classes never clash with
# Stream Video's own stream.video.sfu.* in an app that ships both, and records where they came
# from, with each copy's SHA-256, in the proto folder's SOURCE.
# Usage: scripts/sync-sfu-protos.sh <path to a stream-video-android clone> [ref, default v1.39.0]
set -euo pipefail
video="$1"
ref="${2:-v1.39.0}"
root="$(cd "$(dirname "$0")/.." && pwd)"
from="stream-video-android-core/src/main/proto"
to="$root/stream-agents-android-voice-webrtc/src/main/proto"
package="io.getstream.agents.android.voice.internal.sfu.proto"
sha="$(git -C "$video" rev-parse "$ref^{commit}")"

# <path under proto/> <java_package suffix>
files=(
  "video/sfu/event/events.proto event"
  "video/sfu/models/models.proto models"
  "video/sfu/signal_rpc/signal.proto signal"
)

for entry in "${files[@]}"; do
  read -r path suffix <<< "$entry"
  source="$(git -C "$video" show "$sha:$from/$path")"
  if grep -q '^option java_package' <<< "$source"; then
    echo "$path already has a java_package; check the injection by hand." >&2
    exit 1
  fi
  if [ "$(grep -c '^option java_multiple_files' <<< "$source")" != 1 ]; then
    echo "$path: expected one 'option java_multiple_files' line to put java_package before." >&2
    exit 1
  fi
  mkdir -p "$(dirname "$to/$path")"
  awk -v line="option java_package = \"$package.$suffix\";" \
    '/^option java_multiple_files/ { print line } { print }' <<< "$source" > "$to/$path"
done

{
  echo "# Copied from GetStream/stream-video-android with option java_package added."
  echo "# Refresh with scripts/sync-sfu-protos.sh <clone> <ref>; never edit by hand."
  echo "video_ref=$ref"
  echo "video_commit=$sha"
  for entry in "${files[@]}"; do
    read -r path _ <<< "$entry"
    echo "$(shasum -a 256 "$to/$path" | cut -d' ' -f1) $path"
  done
} > "$to/SOURCE"

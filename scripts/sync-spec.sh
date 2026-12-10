#!/bin/bash
# Copies the GetStream/Agents files this SDK is checked and generated against into spec/ (and the
# sample's UIComponents.json), records where they came from in spec/SOURCE, and regenerates the
# models. Usage: scripts/sync-spec.sh <path to a GetStream/Agents clone> [ref, default origin/main]
set -euo pipefail
agents="$1"
ref="${2:-origin/main}"
root="$(cd "$(dirname "$0")/.." && pwd)"
sha="$(git -C "$agents" rev-parse "$ref")"

copy() { git -C "$agents" show "$sha:$1" > "$root/$2"; }
copy acceleration/api/openapi.yaml spec/openapi.yaml
copy acceleration/internal/api/sessionws.go spec/router/sessionws.go
copy acceleration/internal/session/tool_call_state.go spec/router/tool_call_state.go
copy examples/voice_agents/swift_assistant/app/SwiftAssistant/UIComponents.json \
  stream-agents-android-sample/src/main/assets/UIComponents.json

previous="$(sed -n 's/^agents_commit=//p' "$root/spec/SOURCE")"
{
  echo "# Files copied from GetStream/Agents. Refresh with scripts/sync-spec.sh <ref>."
  echo "agents_commit=$sha"
  for p in acceleration/api/openapi.yaml acceleration/internal/api/sessionws.go \
    acceleration/internal/session/tool_call_state.go \
    examples/voice_agents/swift_assistant/app/SwiftAssistant/UIComponents.json; do
    echo "$(git -C "$agents" rev-parse "$sha:$p") $p"
  done
} > "$root/spec/SOURCE"

(cd "$root" && uv run generate.py)

echo "Agents commits since $previous that touched these files:"
git -C "$agents" log --oneline "$previous..$sha" -- acceleration/api/openapi.yaml \
  acceleration/internal/api/sessionws.go acceleration/internal/session/tool_call_state.go \
  examples/voice_agents/swift_assistant/app/SwiftAssistant/UIComponents.json

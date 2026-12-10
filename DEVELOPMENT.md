# Working on the Android SDK

How the package is built, tested and released, and what it depends on. Using it is in the [README](README.md).

## What is deliberately not here

The router is server-side only by default: a handful of operations are marked
`x-client-accessible` in the spec and everything else answers a device 403. This SDK uses twenty-four
of them plus the event socket, and `generate.py` fails if the list names anything the spec does
not open.

| Not here | Ask your backend for |
| --- | --- |
| Writing a config, syncing a folder, dispatching agents | The agent's name, which is all the app needs |
| A token for the user | The token `setUser` is given, which the router, Chat and Video all take |
| Moving a guest's history onto the account they signed up with | Nothing: the backend that authenticated them does it |
| Changing a session's models or voice | Your backend, which has the Go or Node SDK's `update` |
| Interrupting over HTTP | Nothing: `interrupt()` goes over the socket |
| Making a scheduled task, changing its instructions, or running one by hand | Your backend, acting for the user |

Every HTTP request sends `Authorization: Bearer <jwt>` (with `?api_key=` in `api_key` mode), and
every session socket handshake also offers `Sec-WebSocket-Protocol: stream-agents.v1,
stream-auth.<jwt>`. The token is the user's own JWT, or—against a local router running
`ROUTER_AUTH_MODE=noauth` with `DEVELOPMENT=true`—an unsigned token (`{"typ":"JWT"}`, `alg` unset,
empty signature) naming `app_id`, optional `organization_id`, and the user (`kind` `authenticated`
with `user_id`, or `anonymous` with no user). Credentials never go in the socket's query string.

## Files from GetStream/Agents

The router lives in [GetStream/Agents](https://github.com/GetStream/Agents). What this SDK is
generated and checked against is copied from there into `spec/`, and `spec/SOURCE` names the
Agents commit and the blob of each file:

| Here | In GetStream/Agents | Read by |
| --- | --- | --- |
| `spec/openapi.yaml` | `acceleration/api/openapi.yaml` | `generate.py`, `PostureTest` |
| `spec/router/sessionws.go` | `acceleration/internal/api/sessionws.go` | `WireTest` |
| `spec/router/tool_call_state.go` | `acceleration/internal/session/tool_call_state.go` | `WireTest` |
| `stream-agents-android-sample/src/main/assets/UIComponents.json` | `examples/voice_agents/swift_assistant/app/SwiftAssistant/UIComponents.json` | the sample |

`scripts/sync-spec.sh <agents clone> [ref]` copies them again, rewrites `spec/SOURCE` and
regenerates the models. The `Agents drift` workflow reads the same files from Agents' `main` every
working day and fails when the SDK no longer agrees with them.

## Regenerating the models

The spec in `spec/openapi.yaml` is the source of truth. The generated models are committed and
`internal`; every public type is hand-written in `stream-agents-android-core`, so a field the spec
adds is invisible until it is wrapped.

```bash
uv run generate.py --check   # does the list still agree with the spec?
uv run generate.py           # regenerate, with openapi-generator in Docker
```

The `Generated models` workflow fails a pull request whose models don't match the spec.

## Building and testing

JDK 17 and an Android SDK with platform 37.

```bash
./gradlew spotlessApply                  # ktfmt (kotlinlang style) and license headers
./gradlew spotlessCheck lint apiCheck    # what CI checks, with the build and the tests
./gradlew :testCoverage                  # unit tests of every library, with coverage
./gradlew apiDump                        # after an intended public API change

# the live tests against a running router
VISION_AGENTS_URL=http://localhost:8091 VISION_AGENTS_CUSTOMER_ID=examples \
  ./gradlew :stream-agents-android-core:testDebugUnitTest

# a device token's 403s against a router in api_key mode
INTEGRATION_ROUTER_URL=http://localhost:8099 INTEGRATION_ROUTER_KEY=vak_live_… \
  INTEGRATION_ROUTER_SECRET=vas_live_… ./gradlew :stream-agents-android-core:testDebugUnitTest
```

`StreamClientsTest` is what keeps a second Stream connection from being opened: sessions asking
at once share one client, the app's own is used and left connected, and `disconnect` closes only
what was built. `PostureTest` drives every operation the SDK has against the loopback router and
fails if any is one the spec does not mark `x-client-accessible`. `KeyedRouterPostureTest` runs
only with `INTEGRATION_ROUTER_KEY` set; the router it needs is set up as in the
[JavaScript README](https://github.com/GetStream/Agents/blob/main/sdks/js/README.md#working-on-this-package).

The unit tests are plain JVM tests, run by the Android Gradle plugin with no emulator.

## Releasing

Releases follow the Stream build conventions, as in the other Stream Android SDKs:

- **A release:** run the `Publish New Version` workflow on `develop` and choose the part of the
  version to raise. It sets `version` in `gradle.properties`, publishes
  `io.getstream:stream-agents-android-{core,ui,voice,openui,a2ui}` to `https://stream-io-repo.com`,
  tags `vX.Y.Z`, writes the GitHub release from the pull request titles, and merges into `main`.
  It waits for approval in the `publish` environment.
- **A snapshot:** run the `Publish Snapshot` workflow. It publishes
  `X.Y.Z-<yyyyMMddHHmm>-SNAPSHOT`, one patch above `version`, which expires after 7 days.

Don't change `version` by hand. Releases up to 0.9.1 were published from GetStream/Agents
(`sdk-kotlin-v*` tags there); 0.9.2 is the first from this repository.

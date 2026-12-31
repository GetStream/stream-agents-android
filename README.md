# Stream Agents Android SDK

<p align="center">
  <a href="https://github.com/GetStream/stream-agents-android/actions/workflows/android.yml"><img src="https://github.com/GetStream/stream-agents-android/actions/workflows/android.yml/badge.svg" alt="Android CI" /></a>
  <a href="https://browse.stream-io-repo.com/releases/Vision-Agents"><img src="https://img.shields.io/badge/Maven-0.9.3-green" alt="Maven 0.9.3" /></a>
  <a href="https://developer.android.com/about/versions"><img src="https://img.shields.io/badge/minSdk-24-lightblue" alt="minSdk 24" /></a>
  <a href="https://kotlinlang.org"><img src="https://img.shields.io/badge/Kotlin-2.1%2B-purple" alt="Kotlin 2.1+" /></a>
  <a href="https://developer.android.com/compose"><img src="https://img.shields.io/badge/Jetpack-Compose-4285f4" alt="Jetpack Compose" /></a>
</p>

<div align="center">

![stream-agents-android-core](https://img.shields.io/badge/stream--agents--android--core-0.50%20MB-lightgreen)
![stream-agents-android-ui](https://img.shields.io/badge/stream--agents--android--ui-1.47%20MB-lightgreen)
![stream-agents-android-voice](https://img.shields.io/badge/stream--agents--android--voice-1.00%20MB-lightgreen)
![stream-agents-android-voice-webrtc](https://img.shields.io/badge/stream--agents--android--voice--webrtc-5.15%20MB-lightgreen)
![stream-agents-android-voice-piccolo](https://img.shields.io/badge/stream--agents--android--voice--piccolo-3.92%20MB-lightgreen)
![stream-agents-android-openui](https://img.shields.io/badge/stream--agents--android--openui-0.76%20MB-lightgreen)
![stream-agents-android-a2ui](https://img.shields.io/badge/stream--agents--android--a2ui-0.48%20MB-lightgreen)

</div>

Kotlin/Android SDK for the open source [Stream Agents Go framework](https://github.com/getstream/agents). You probably want to star the main repo. 

* **Build quickly**. You can build complicated text and voice agents, for support, legal, healthcare etc. (be sure to get the skills getstream.io/SKILL.md)
* **Sovereign AI**. No lock in to specific model persistence or memory, Swap instantly when better models come out, or when you want a cheaper open model (or your own)
* **Performance and edge**. Fast Go backend, hosted version runs on an edge network around the world for optimal performance. WARP for fast audio.

Features: Compose UI, Stateflow state, Voice & Telephony, Connectors (slack, linear...), Sandboxes, Routing, Search, Cost controls, Progressive tool loading, Memory & knowledge, Video

On the left you see our standard UI components.
On the right a customized version where AI implemented a new UI on top of the state layer.

<table>
  <tr>
  <td align="center" valign="top" width="50%">

<img src="docs/ui-state-default-ui.webp" alt="Standard UI components showing empty state, active chat, and voice AI" width="225" />

**Standard UI components**

  </td>
  <td align="center" valign="top" width="50%">

<img src="docs/ui-state-lix-ui.webp" alt="LIX custom UI built with AI and a Dribbble design showing empty state, active chat, and voice AI" width="225" />

**AI + [Dribbble design](https://dribbble.com/shots/27426306-AI-Assistant-Mobile-App) on top of State layer**

  </td>
  </tr>
</table>

## Quick Links

- [Quickstart](https://getstream.io/agents/docs/quickstart/?client=kotlin&server=go-golang): build an agent and connect an Android app to it
- [Documentation](https://getstream.io/agents/docs/): agents, sessions, tools, connectors and auth
- [State](https://getstream.io/agents/docs/state/?client=kotlin): a custom UI on `AgentSessionState` and `VoiceState`
- [UI and theming](https://getstream.io/agents/docs/ui/?client=kotlin): `StreamAITheme` and the component factories
- Sample apps: [`stream-agents-android-sample`](stream-agents-android-sample) (Juno), a complete assistant; [`stream-agents-android-default-sample`](stream-agents-android-default-sample), the default composables with an offline preview; [`stream-agents-android-demo-sample`](stream-agents-android-demo-sample), chat, voice and device tools with Stream Chat's AI components; and [`stream-agents-android-lix-sample`](stream-agents-android-lix-sample), a custom-designed assistant built on the component factories
- [`stream-android` agent skill](https://getstream.io/agent-skills/docs/skills/stream-android/): teaches Claude Code, Cursor or Codex to build with this SDK. Add it with `getstream skills stream-android`, or start from [getstream.io/SKILL.md](https://getstream.io/SKILL.md)
- [MCP server](https://getstream.io/cli/docs/mcp/): gives your coding agent access to your Stream apps

## UI Components

Drop in `AgentSessionScreen` and `VoiceScreen` for a complete assistant experience, or customize any slot with `AgentSessionComponentFactory`, `VoiceComponentFactory`, and `StreamAITheme`:

<table>
  <tr>
    <td align="center" valign="top" width="33%">
      <img src="docs/images/chat.png" alt="Chat UI with collapsible reasoning, Markdown tables, and syntax-highlighted Kotlin code blocks" width="260" /><br />
      <strong>Chat, Reasoning &amp; Markdown</strong><br />
      <sub>Streaming text, collapsible reasoning, tables, LaTeX math, code blocks, dictation &amp; attachments</sub>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="docs/images/tools.png" alt="On-device tool calls, OAuth connector sign-in card, and human-in-the-loop approval card" width="260" /><br />
      <strong>Tools, Approvals &amp; OAuth</strong><br />
      <sub>Device tools, human-in-the-loop approval cards, and in-chat connector sign-in</sub>
    </td>
    <td align="center" valign="top" width="33%">
      <img src="docs/images/voice.png" alt="Real-time VoiceScreen with AGSL VoiceGlow visualization, live captions, tool activity, and call controls" width="260" /><br />
      <strong>Real-Time Voice &amp; Vision</strong><br />
      <sub>AGSL-backed <code>VoiceGlow</code> / <code>VoiceWave</code>, live captions, tool activity &amp; camera vision</sub>
    </td>
  </tr>
</table>

Try the default composables interactively — with zero backend or WebRTC setup — in [`stream-agents-android-default-sample`](stream-agents-android-default-sample).

## Generative UI

Pair `AgentSessionScreen`'s `ui` parameter with `stream-agents-android-openui` and `stream-agents-android-a2ui` so agents can reply with interactive Jetpack Compose UI instead of plain text — combining built-in components (charts, callouts, forms, chips, follow-ups) with your own app-specific composables:

<table>
  <tr>
    <td align="center" valign="top" width="50%">
      <img src="docs/images/genui-openui.png" alt="OpenUI generative UI card with grouped bar chart, callout, filter chips, and follow-up actions" width="280" /><br />
      <strong>Built-in OpenUI Components</strong><br />
      <sub>Charts, callouts, interactive forms, chips, and follow-up actions with zero custom composable code</sub>
    </td>
    <td align="center" valign="top" width="50%">
      <img src="docs/images/genui-custom.png" alt="Custom Jetpack Compose widgets inside an OpenUI card: restaurant cards, availability gauge, and interactive table selector" width="280" /><br />
      <strong>Custom Native Compose Widgets</strong><br />
      <sub>Mix your own branded composables (<code>RestaurantCard</code>, <code>AvailabilityGauge</code>, <code>SeatSelector</code>) into agent replies</sub>
    </td>
  </tr>
</table>

Wire one or both renderers into `AgentSessionScreen` with `AIUIHost` (see [`stream-agents-android-sample`](stream-agents-android-sample) for a complete OpenUI + A2UI setup with custom components):

```kotlin
import io.getstream.agents.android.openui.generativeui.OpenUIRenderer
import io.getstream.agents.android.ui.AIUIHost
import io.getstream.agents.android.ui.AgentSessionScreen

val uiHost = remember(state) {
    AIUIHost(
        renderers = listOf(OpenUIRenderer()),
        components = myCustomComponents,
    ) { action ->
        state.createResponse(action.label, uiAction = action.json)
    }
}

AgentSessionScreen(state = state, ui = uiHost)
```

## Requirements

`minSdk` 24 and `compileSdk` 35, Android Gradle plugin 8.6 or later, and Kotlin 2.1 or later with the Compose compiler plugin.

## Modules

Add only the modules your app needs. An app that only chats never pulls in WebRTC or asks for the microphone.

| Module | Artifact | What it provides |
| --- | --- | --- |
| Core | `stream-agents-android-core` | The client (`StreamAgents`), sessions (`AgentSession`), responses, tools (`AgentTool`), guests and scheduled tasks. No Compose, no WebRTC. |
| UI | `stream-agents-android-ui` | Drop-in Compose chat: `AgentSessionScreen`, `MessageList`, `MessageComposer`, reasoning, tool call and approval cards, and `StreamAITheme`. Depends on core. |
| Voice | `stream-agents-android-voice` | Real-time voice over Stream's SFU, and camera vision: `VoiceSession`, `VoiceState`, `VoiceScreen`, `VoiceControls`, `VoiceGlow`, `VoiceWave`. Depends on core and UI. Declares `RECORD_AUDIO`. |
| Voice transport | `stream-agents-android-voice-webrtc` or `-voice-piccolo` | How the call's audio travels, over WebRTC or Piccolo. Add exactly one; there is nothing to call. |
| OpenUI, A2UI | `stream-agents-android-openui`, `-a2ui` | Render the interactive UI an agent writes, in OpenUI or A2UI. |

## Installation

The SDK and the Stream libraries it uses come from Stream's Maven repository:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://stream-io-repo.com") {
            content { includeGroup("io.getstream") }
        }
    }
}

// build.gradle.kts, with the Compose compiler plugin applied
android {
    buildFeatures { compose = true }
}

dependencies {
    implementation("io.getstream:stream-agents-android-ui:0.9.3")
    // Only for real-time voice
    implementation("io.getstream:stream-agents-android-voice:0.9.3")
    implementation("io.getstream:stream-agents-android-voice-webrtc:0.9.3")
    // For the snippets below: setContent, BackHandler and the mic icon
    implementation(platform("androidx.compose:compose-bom:2026.06.01"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.material:material-icons-extended")
}
```

The UI and voice modules bring Material 3 and the rest of Compose. The app declares `INTERNET` in its manifest. For voice it also declares, and asks for at runtime, `POST_NOTIFICATIONS` (without it the call's notification is not shown on Android 13 and later), `BLUETOOTH_CONNECT` (without it a Bluetooth headset is not used on Android 12 and later) and, to show the agent the camera, `CAMERA`; `VoiceScreen` asks for the microphone itself.

A voice call needs one transport beside `stream-agents-android-voice`: `stream-agents-android-voice-webrtc` or `stream-agents-android-voice-piccolo`, never both. With none or both, a call fails with `AgentsException.Configuration`: `VoiceSession.start` and `resume` throw it, `join` reports it in `failure`, and `VoiceState` goes to `CallConnectionState.Failed`. For Piccolo, also add `includeGroup("io.getstream.piccolo")` to the Stream repository above.

**Upgrading from 0.9.x:** add `stream-agents-android-voice-webrtc` to keep voice as it was.

## Quickstart

### 1. Sign in and open a session

Create `StreamAgents` once, with your Stream API key and the app's context, and set the user. In development, paste a token from `getstream token jlahey --ttl 2h`. In production, pass a `TokenProvider` that fetches the token from your backend; it is asked again when the token expires.

```kotlin
import android.app.Application
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User

lateinit var agents: StreamAgents

class AgentsApp : Application() {
    override fun onCreate() {
        super.onCreate()
        // With the context, the socket waits for the network and lets go in the background.
        agents = StreamAgents(apiKey = "your_api_key", context = this)
    }
}

fun signIn() {
    agents.setUser(User(id = "jlahey"), token = "your_user_token")
}

suspend fun startSession(): AgentSession = agents.agent("my-agent").sessions.create()
```

Name the class in `AndroidManifest.xml`: `<application android:name=".AgentsApp">`.

### 2. Send a message with `responses.create`

`session.responses.create` asks the agent something in writing and returns an `AgentResponse` that you can stream with `events()` or `textDeltas()` and wait on with `await()` or `awaitResult()`:

```kotlin
import io.getstream.agents.android.core.AgentEvent

suspend fun ask() {
    val session = startSession()
    try {
        // Stream tokens as they arrive:
        val response = session.responses.create("Where is order 1042?")
        response.events().collect { event ->
            if (event.kind == AgentEvent.Kind.ResponseDelta) print(event.text)
        }

        // Or wait for the complete answer directly:
        val answer = session.responses.create("When will it arrive?").await()
    } finally {
        session.close()
    }
}
```

Pass `images`, `audio`, `maxOutputTokens`, `reasoningEffort`, or `uiAction` to `responses.create`, or read past turns back with `session.responses.list()` and `session.responses.items(responseId)`. See [Sending messages and reading history](https://getstream.io/agents/docs/responses-create/?client=kotlin).

### 3. Get an `AgentSessionState`

`AgentSessionState` (from `stream-agents-android-ui`) is the state holder for a chat screen. It combines persisted history, streaming replies, reasoning, tool calls, and connection status into `StateFlow`s (`messages`, `status`, `activeToolCalls`, `connection`) and exposes actions like `createResponse(text)` and `interrupt()`.

Create one directly in Compose with `rememberAgentSessionState` (retained across configuration changes), or tie it to your own `ViewModel` with `AgentSessionState.create`:

```kotlin
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.getstream.agents.android.ui.AgentSessionState

class ChatViewModel : ViewModel() {
    val state: AgentSessionState = AgentSessionState.create(scope = viewModelScope) {
        startSession()
    }

    fun send(text: String) = state.createResponse(text)
}
```

If you already hold an open `AgentSession`, wrap it with `AgentSessionState.fromSession(session, viewModelScope)`. For building a custom UI on top of `AgentSessionState` and `VoiceState`, see the [State documentation](https://getstream.io/agents/docs/state/?client=kotlin).

### 4. Show a chat screen

Pass `AgentSessionState` to `AgentSessionScreen` for a drop-in chat UI (or build your own UI by collecting `state.messages` and `state.status`):

```kotlin
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.getstream.agents.android.ui.AgentSessionScreen
import io.getstream.agents.android.ui.StreamAITheme
import io.getstream.agents.android.ui.rememberAgentSessionState

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        signIn() // Call this when the user signs in
        setContent {
            StreamAITheme {
                val state = rememberAgentSessionState { startSession() }
                AgentSessionScreen(state, suggestions = listOf("What can you help with?"))
            }
        }
    }
}
```

### 5. Add real-time voice

Build `StreamAgents` in step 1 with `calls = true`. `rememberVoiceState(session = state.session)` is a call on the chat's own session, so chat and voice share one transcript. This adds a microphone button to the chat's top bar that switches to the call:

```kotlin
import io.getstream.agents.android.ui.AgentSessionComponentFactory
import io.getstream.agents.android.ui.TopBarParams
import io.getstream.agents.android.voice.VoiceScreen
import io.getstream.agents.android.voice.rememberVoiceState
// plus the Compose imports Android Studio adds: BackHandler, Row, IconButton, Icons.Outlined.Mic...

@Composable
fun ChatWithVoice() {
    val state = rememberAgentSessionState { startSession() }
    val voice = rememberVoiceState(session = state.session)
    var inVoice by rememberSaveable { mutableStateOf(false) }

    if (inVoice) {
        BackHandler { voice.hangUp(); inVoice = false }
        VoiceScreen(state = voice, autoStart = true)
    } else {
        val micButton = remember { MicButton { inVoice = true } }
        AgentSessionScreen(state, componentFactory = micButton)
    }
}

private class MicButton(private val onTap: () -> Unit) : AgentSessionComponentFactory {
    @Composable
    override fun TopBar(params: TopBarParams) {
        Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = onTap) {
                Icon(Icons.Outlined.Mic, contentDescription = "Talk to the agent")
            }
        }
    }
}
```

For a call without a chat, use `rememberVoiceState { VoiceSession.start(context, agents, options = SessionOptions(agent = "my-agent")) }`. To let an agent with the `vision` skill see through the back camera, call `setCameraEnabled(true)` on the call's `VoiceSession`, or join with `join(camera = true)`.

### 6. Run tools on the phone

A tool you register in the app runs on the device, so it can use what only the phone knows. The agent only sees what the tool returns:

```kotlin
import io.getstream.agents.android.core.AgentTool
import io.getstream.agents.android.core.SessionOptions
import kotlinx.serialization.json.jsonPrimitive

val lookupOrder = AgentTool(
    name = "lookup_order",
    description = "Look up one of the user's orders by order number.",
    parameters = AgentTool.strings(mapOf("order_id" to "The order number"), required = listOf("order_id")),
    displayTitle = "Looking up your order",
) { arguments -> orders.find(arguments["order_id"]?.jsonPrimitive?.content.orEmpty()) }

suspend fun startSession(): AgentSession = // replaces the one from step 1
    agents.agent("my-agent").sessions.create(SessionOptions(tools = listOf(lookupOrder)))
```

The agent's `agent.yaml` names the tool in a tool group and defines it with the same description and arguments:

```yaml
tools:
  - name: device
    tools: [lookup_order]
    definitions:
      - name: lookup_order
        description: Look up one of the user's orders by order number.
        display_title: Looking up your order
        parameters:
          type: object
          properties:
            order_id: {type: string, description: The order number}
          required: [order_id]
```

Pass `approval` to have the person allow each call before it runs, or use `AgentTool.typed` to take the arguments as a `@Serializable` class. See [Client-side tools](https://getstream.io/agents/docs/tool-calling-and-dispatch/?client=kotlin#client-side-tools).

## What else is in the box

- **Custom UI at any depth.** Theme the composables with `StreamAITheme`, replace single slots with `AgentSessionComponentFactory` and `VoiceComponentFactory`, or build your own on `AgentSessionState` and `VoiceState`.
- **Conversation history.** Query, search, pin, rename and fork sessions, keep a guest's history before they sign up, and list the reminders an agent scheduled.
- **Connections that recover.** A dropped session socket reconnects by itself and picks up after the last event it read, including across network changes and the app going to the background.
- **A router on your network.** An app targeting SDK 37 reaches a local router (such as the emulator's `10.0.2.2`) only with `ACCESS_LOCAL_NETWORK`, declared and asked for at runtime.

The app only does what a device may: the agent's config, minting user tokens and moving a guest's history onto an account are your backend's, through a server SDK or the Stream CLI.

## Development

Building, testing, regenerating the models and releasing are in [DEVELOPMENT.md](DEVELOPMENT.md).

## License

The SDK is distributed under the [Apache License 2.0](LICENSE).

/*
 * Copyright (c) 2014-2026 Stream.io Inc. All rights reserved.
 *
 * Licensed under the Stream License;
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://github.com/GetStream/stream-agents-android/blob/main/LICENSE
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.voice

import android.content.ContextWrapper
import io.getstream.agents.android.core.AgentEvent
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.AgentTool
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.SessionOptions
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.Turn
import io.getstream.agents.android.core.TurnStep
import io.getstream.agents.android.core.User
import io.getstream.agents.android.core.VoiceCallRecord
import io.getstream.agents.android.voice.internal.sfu.TestConnection
import io.getstream.agents.android.voice.internal.sfu.coordinator.SfuJoinException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

private const val CHAT_SESSION =
    """{"id":"s1","call_id":"","call_type":"","user_id":"john","agent_id":"a1","state":"live","modality":"chat","created_at":"2026-09-24T04:03:19Z","text":true}"""

private const val CALL_SESSION =
    """{"id":"s1","call_id":"s1","call_type":"agent","user_id":"john","agent_id":"a1","state":"live","modality":"voice","created_at":"2026-09-24T04:03:19Z","text":false}"""

/** The threads [Dispatchers.IO] has at most, unless a property says otherwise. */
private val IO_THREADS = maxOf(64, Runtime.getRuntime().availableProcessors())

class VoiceStateTest {

    @Test
    fun resolvesTargetPhaseAndActiveFlags() {
        val speaking =
            resolveVoiceTargetPhase(
                agentIsAudible = true,
                personSpeaking = false,
                conversationState = SessionSocketState.State.Responding,
                latestTurnIsUser = false,
                awaitingVoiceForReply = false,
            )
        assertEquals(CallConnectionState.Speaking, speaking)
        assertTrue(speaking.isActive)

        val working =
            resolveVoiceTargetPhase(
                agentIsAudible = false,
                personSpeaking = false,
                conversationState =
                    SessionSocketState.State.Working(listOf("web_search", "calendar")),
                latestTurnIsUser = false,
                awaitingVoiceForReply = false,
            )
        assertEquals(CallConnectionState.Working(listOf("web_search", "calendar")), working)
        assertTrue(working.isActive)

        val listening =
            resolveVoiceTargetPhase(
                agentIsAudible = false,
                personSpeaking = true,
                conversationState = SessionSocketState.State.Idle,
                latestTurnIsUser = false,
                awaitingVoiceForReply = false,
            )
        assertEquals(CallConnectionState.Listening, listening)
        assertTrue(listening.isActive)
    }

    @Test
    fun captionPacingHoldsIncompleteWords() {
        assertEquals("Hello", VoiceCaptionTracker.said("Hello world", 8))
        assertEquals("Hello world", VoiceCaptionTracker.said("Hello world", 11))
        assertEquals("", VoiceCaptionTracker.said("Hello", 3))
    }

    @Test
    fun previewStartsMutesAndHangsUp() {
        val state = VoiceState.preview(phase = CallConnectionState.Idle)
        assertFalse(state.isActive.value)

        state.start()
        assertTrue(state.isActive.value)
        assertEquals(CallConnectionState.Listening, state.phase.value)

        state.toggleMute()
        assertTrue(state.isMuted.value)

        state.hangUp()
        assertFalse(state.isActive.value)
        assertEquals(CallConnectionState.Idle, state.phase.value)
    }

    @Test
    fun excludesPreExistingChatTurnsFromLiveVoice() {
        val chatTurn =
            Turn(
                id = "chat-1",
                speaker = Turn.Speaker.Agent,
                text = "Previous text reply",
                at = Instant.fromEpochMilliseconds(1_000L),
            )
        val voiceTurn =
            Turn(
                id = "voice-1",
                speaker = Turn.Speaker.Person(null),
                text = "Hello LIX",
                at = Instant.fromEpochMilliseconds(2_000L),
            )

        assertNull(filterLiveVoiceTurn(listOf(chatTurn), setOf("chat-1")))
        assertEquals(voiceTurn, filterLiveVoiceTurn(listOf(chatTurn, voiceTurn), setOf("chat-1")))
    }

    @Test
    fun showsTheToolsOfTheAnswerOnTheCallUntilTheAgentTalksThenOnlyThoseRunningOrFailed() {
        val at = Instant.fromEpochMilliseconds(1_000L)
        fun call(
            id: String,
            turn: String,
            status: AgentEvent.ToolCallState.Status,
            durationMs: Long,
            progress: String = "",
        ) =
            AgentEvent.ToolCallState(
                id = id,
                tool = "look_up_order",
                turnId = turn,
                status = status,
                progress = progress,
                startedAt = null,
                durationMs = durationMs,
                approvedAt = null,
                rejectedAt = null,
                error = "",
            )
        fun agent(id: String, call: AgentEvent.ToolCallState, done: Boolean) =
            Turn(
                id = id,
                speaker = Turn.Speaker.Agent,
                text = "",
                at = at,
                steps = listOf(TurnStep.ToolCall(call, at)),
                isDone = done,
            )
        fun answer(id: String, text: String) =
            Turn(id = id, speaker = Turn.Speaker.Agent, text = text, at = at)
        val written =
            agent("t0", call("c0", "t0", AgentEvent.ToolCallState.Status.Success, 50L), done = true)
        val startedAt = HashMap<String, Long>()

        // The agent opens the call with a tool right after an answer written before it: only the
        // call's own answer is the call screen's.
        val greeting =
            agent(
                "t1",
                call(
                    "c1",
                    "t1",
                    AgentEvent.ToolCallState.Status.InProgress,
                    1_200L,
                    "Finding A-1042",
                ),
                done = false,
            )
        val running =
            voiceToolCalls(
                listOf(written, greeting),
                isAnswering = true,
                setOf("t0"),
                startedAt,
                nowMillis = 10_000L,
            )
        assertEquals(listOf("c1"), running.map { it.id })
        assertEquals(
            "Finding A-1042" to "Look up order",
            running.single().title to running.single().detail,
        )
        assertEquals(8_800L, running.single().startedAtMillis, "as long ago as it has run")

        val finished = call("c1", "t1", AgentEvent.ToolCallState.Status.Success, 1_900L)
        val shown =
            listOf(
                VoiceToolCall(
                    "c1",
                    "Look up order",
                    AgentEvent.ToolCallState.Status.Success,
                    null,
                    8_800L,
                    1_900L,
                )
            )
        val stillOnIt = agent("t1", finished, done = false)
        assertEquals(
            shown,
            voiceToolCalls(
                listOf(written, stillOnIt),
                isAnswering = false,
                setOf("t0"),
                startedAt,
                11_000L,
            ),
            "its turn is not done",
        )
        val answered = agent("t1", finished, done = true)
        assertEquals(
            shown,
            voiceToolCalls(
                listOf(written, answered),
                isAnswering = true,
                setOf("t0"),
                startedAt,
                11_000L,
            ),
            "still answering",
        )

        assertEquals(
            emptyList(),
            voiceToolCalls(
                listOf(written, answered),
                isAnswering = false,
                setOf("t0"),
                startedAt,
                12_000L,
            ),
            "done",
        )

        // As on a call: the router counts the agent on the answer while it talks, so it is never
        // done there. The done call goes once the agent talks; one still running stays.
        val carried = listOf(written, answered, answer("t2", ""))
        assertEquals(
            shown,
            voiceToolCalls(carried, isAnswering = true, setOf("t0"), startedAt, 12_000L),
            "no words yet",
        )
        val next = call("c2", "t2", AgentEvent.ToolCallState.Status.InProgress, 0L)
        val talking =
            Turn(
                id = "t2",
                speaker = Turn.Speaker.Agent,
                text = "Just a second.",
                at = at,
                steps = listOf(TurnStep.ToolCall(next, at)),
            )
        val whileTalking =
            voiceToolCalls(
                listOf(written, answered, talking),
                isAnswering = true,
                setOf("t0"),
                startedAt,
                12_000L,
            )
        assertEquals(
            listOf("c2"),
            whileTalking.map { it.id },
            "the running call stays, the done one goes",
        )
        val told = listOf(written, answered, answer("t2", "Your order ships today."))
        assertEquals(
            emptyList(),
            voiceToolCalls(told, isAnswering = true, setOf("t0"), startedAt, 12_000L),
            "talking, nothing running",
        )

        // A failure stays once the agent talks: it says what went wrong.
        val failedCall = call("c3", "t2", AgentEvent.ToolCallState.Status.Failed, 90L)
        val failing =
            Turn(
                id = "t2",
                speaker = Turn.Speaker.Agent,
                text = "Your order ships today.",
                at = at,
                steps = listOf(TurnStep.ToolCall(failedCall, at)),
            )
        val afterFailure =
            voiceToolCalls(
                listOf(written, answered, failing),
                isAnswering = true,
                setOf("t0"),
                startedAt,
                13_000L,
            )
        assertEquals(
            listOf("c3"),
            afterFailure.map { it.id },
            "the failure stays while the agent talks",
        )
    }

    @Test
    fun mapsAgentErrorContextsToTypedVoiceTroubles() {
        assertEquals(VoiceTrouble.SpeechRecognition, voiceTroubleForContext("stt"))
        assertEquals(VoiceTrouble.Model, voiceTroubleForContext("llm"))
        assertEquals(VoiceTrouble.Model, voiceTroubleForContext("sts"))
        assertEquals(VoiceTrouble.VoiceSynthesis, voiceTroubleForContext("tts"))
        assertEquals(VoiceTrouble.Agent, voiceTroubleForContext("other"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun forSessionWaitsForSessionAndCancelsCleanlyOnHangUp() = runTest {
        val sessionFlow = MutableStateFlow<AgentSession?>(null)
        val state = VoiceState.forSession(scope = this, session = sessionFlow)

        assertFalse(state.isActive.value)
        assertEquals(CallConnectionState.Idle, state.phase.value)

        state.start()
        testScheduler.runCurrent()
        assertTrue(state.isActive.value)
        assertEquals(CallConnectionState.Connecting, state.phase.value)

        state.hangUp()
        testScheduler.runCurrent()
        assertFalse(state.isActive.value)
        assertEquals(CallConnectionState.Idle, state.phase.value)
    }

    @Test
    fun forSessionFailsWithoutAndroidContext() = runBlocking {
        val chatSessionJson =
            """{"id":"s1","call_id":"","call_type":"","user_id":"john","agent_id":"a1","state":"live","modality":"chat","created_at":"2026-09-24T04:03:19Z","text":true}"""
        val router = TestRouter().apply { answer = { Reply(200, chatSessionJson) } }
        try {
            val agents = StreamAgents(url = router.url, customerId = "acme")
            val chat = agents.agent("docs").chat()
            val sessionFlow = MutableStateFlow<AgentSession?>(chat)
            val state = VoiceState.forSession(scope = this, session = sessionFlow)

            state.start()
            val failed =
                withTimeout(5.seconds) { state.phase.first { it == CallConnectionState.Failed } }
            assertEquals(CallConnectionState.Failed, failed)
            val trouble = state.error.value
            assertTrue(
                trouble is VoiceTrouble.Custom &&
                    trouble.detail.contains("Context", ignoreCase = true)
            )

            state.close()
            chat.close()
            agents.close()
        } finally {
            router.close()
        }
    }

    @Test
    fun `a start after a failed one leaves the failed voice session first`() =
        onRouter { router, agents, scope ->
            val made = CopyOnWriteArrayList<VoiceSession>()
            val state =
                VoiceState.createInternal(scope) {
                    VoiceSession.resume(ContextWrapper(null), agents, "s1").also { made += it }
                }

            state.start()
            // With no Stream key the join fails, and the voice session it was on stays open.
            withTimeout(5.seconds) { state.phase.first { it == CallConnectionState.Failed } }
            val failed = made.single()
            assertTrue(failed.session.isConnected.value)

            state.start()
            until { made.size == 2 }
            until { !failed.session.isConnected.value }
            assertTrue(
                router.socketsClosed.isNotEmpty(),
                "the failed voice session's socket was never closed",
            )
            state.close()
        }

    @Test
    fun `hanging up while the agent is put on the call takes it off again`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val creating = CompletableDeferred<Unit>()
            val left = CompletableDeferred<Unit>()
            val state =
                VoiceState.createInternal(scope, onLeave = { left.complete(Unit) }) {
                    creating.complete(Unit)
                    awaitCancellation()
                }

            state.start()
            withTimeout(5.seconds) { creating.await() }
            state.hangUp()

            withTimeout(5.seconds) { left.await() }
            assertEquals(CallConnectionState.Idle, state.phase.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `a voice session made after hanging up is left`() = onRouter { _, agents, scope ->
        val voice = VoiceSession.resume(ContextWrapper(null), agents, "s1")
        val creating = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val left = AtomicInteger()
        val state =
            VoiceState.createInternal(scope, onLeave = { left.incrementAndGet() }) {
                creating.complete(Unit)
                // Made whatever happens meanwhile, as a session the router already opened is.
                suspendCoroutine { done -> release.invokeOnCompletion { done.resume(Unit) } }
                voice
            }

        state.start()
        withTimeout(5.seconds) { creating.await() }
        state.hangUp()
        release.complete(Unit)

        until { !voice.session.isConnected.value }
        until { left.get() == 1 }
        assertEquals(CallConnectionState.Idle, state.phase.value)
    }

    @Test
    fun `a start waits for the hang-up before it, so its leave cannot stop the new call`() =
        runBlocking {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val creates = AtomicInteger()
                val leaving = CompletableDeferred<Unit>()
                val leaveHeld = CompletableDeferred<Unit>()
                val state =
                    VoiceState.createInternal(
                        scope,
                        onLeave = {
                            leaving.complete(Unit)
                            leaveHeld.await()
                        },
                    ) {
                        creates.incrementAndGet()
                        awaitCancellation()
                    }

                state.start()
                until { creates.get() == 1 }
                state.hangUp()
                withTimeout(5.seconds) { leaving.await() }

                state.start()
                delay(200)
                assertEquals(
                    1,
                    creates.get(),
                    "a start went ahead while the hang-up before it was still leaving",
                )

                leaveHeld.complete(Unit)
                until { creates.get() == 2 }
                state.close()
            } finally {
                scope.cancel()
            }
        }

    @Test
    fun `voice from a chat whose socket stopped for good fails rather than putting the agent on the call`() =
        onRouter { router, agents, scope ->
            val chat = agents.sessions.resume("s1")
            router.script.send(Script.Close(1012, "the router is restarting"))
            until { chat.failure.value != null }
            val state =
                VoiceState.forSession(
                    scope,
                    MutableStateFlow<AgentSession?>(chat),
                    ContextWrapper(null),
                )

            state.start()

            withTimeout(5.seconds) { state.phase.first { it == CallConnectionState.Failed } }
            assertTrue(state.error.value != null)
            assertEquals(
                emptyList(),
                router.requests.filter { it.path.endsWith("/voice") }.map { it.path },
            )
            state.close()
        }

    @Test
    fun `the preview clears the dot when the chat is opened`() {
        val state = VoiceState.preview(hasWaitingInChat = true)
        assertTrue(state.hasWaitingInChat.value)
        assertTrue(state.connectedAt.value != null, "a joined preview has a connection time")

        state.chatOpened()
        assertFalse(state.hasWaitingInChat.value)

        state.hangUp()
        assertNull(state.connectedAt.value)
    }

    @Test
    fun `a permanent audio refusal reports start failure with its cause`() = runBlocking {
        val router = TestRouter().apply { answer = { Reply(200, CALL_SESSION) } }
        val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
        agents.setUser(User("john"), "token")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val device = TestVoiceDevice(TestConnection { it.error("audio_start_failed") })
            val voice = device.voice(agents.sessions.resume("s1"))
            val state = VoiceState.create(scope) { voice }
            state.start()
            until { state.phase.value == CallConnectionState.Failed }
            assertEquals(VoiceTrouble.StartFailed, state.error.value)
            val failure = assertIs<SfuJoinException>(voice.failure.value?.cause)
            assertFalse(failure.isRetryable)
            state.close()
        } finally {
            scope.cancel()
            agents.close()
            router.close()
        }
    }

    @Test
    fun `a mid-call Piccolo close reports the server reason instead of start failure`() =
        runBlocking {
            val router = TestRouter().apply { answer = { Reply(200, CALL_SESSION) } }
            val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
            agents.setUser(User("john"), "token")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val connection = TestConnection()
                val device = TestVoiceDevice(connection)
                val voice = device.voice(agents.sessions.resume("s1"))
                val state = VoiceState.create(scope) { voice }
                state.start()
                until { state.phase.value == CallConnectionState.Ready }
                connection.events.closed("kicked")
                until { state.phase.value == CallConnectionState.Failed }
                assertEquals(VoiceTrouble.Custom("The call ended (kicked)"), state.error.value)
                state.close()
            } finally {
                scope.cancel()
                agents.close()
                router.close()
            }
        }

    @Test
    fun `retry followed immediately by hang up leaves previous session and frees capture`() =
        runBlocking {
            val router = TestRouter().apply { answer = { Reply(200, CALL_SESSION) } }
            val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
            agents.setUser(User("john"), "token")
            val paused = StandardTestDispatcher()
            val scope = CoroutineScope(SupervisorJob() + paused)
            try {
                val first = TestConnection()
                val device = TestVoiceDevice(first, TestConnection())
                val chat = agents.sessions.resume("s1")
                val voice = device.voice(chat)
                val state = VoiceState.create(scope) { voice }
                state.start()
                paused.scheduler.runCurrent()
                until {
                    paused.scheduler.runCurrent()
                    state.phase.value == CallConnectionState.Ready
                }
                // Router restart fails the session while the Piccolo audio link stays active.
                router.script.send(Script.Close(1012, "restart"))
                until {
                    paused.scheduler.runCurrent()
                    state.phase.value == CallConnectionState.Failed
                }

                // Do not advance paused: the lazy replacement job cannot start before hangUp.
                state.start()
                state.hangUp()
                until { !device.running && first.isClosed }

                val second = device.voice(agents.sessions.resume("s1"))
                second.join()
                assertTrue(device.running)
                second.leave()
                until { !device.running }
                state.close()
            } finally {
                scope.cancel()
                agents.close()
                router.close()
            }
        }

    @Test
    fun `a call started right after another was hung up waits for its microphone`() = runBlocking {
        val router = TestRouter().apply { answer = { Reply(200, CALL_SESSION) } }
        val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
        agents.setUser(User("john"), "token")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val held = CountDownLatch(1)
        try {
            val chat = agents.sessions.resume("s1")
            val voice = TestVoiceDevice(TestConnection()).voice(chat)
            val next = TestVoiceDevice(TestConnection()).voice(chat)
            val state = VoiceState.create(scope) { voice }
            state.start()
            until { state.phase.value == CallConnectionState.Ready }
            // Every IO thread is busy, so the hang-up cannot begin to leave yet.
            val busy = AtomicInteger()
            repeat(IO_THREADS) {
                scope.launch(Dispatchers.IO) {
                    busy.incrementAndGet()
                    held.await(10, TimeUnit.SECONDS)
                }
            }
            until { busy.get() == IO_THREADS }

            state.hangUp()
            val joining = scope.launch { next.join() }
            delay(200)
            assertNull(next.failure.value)
            assertTrue(joining.isActive)

            held.countDown()
            withTimeout(5.seconds) { joining.join() }
            assertNull(next.failure.value)
            until { next.isJoined.value }
            next.leave()
            state.close()
        } finally {
            held.countDown()
            scope.cancel()
            agents.close()
            router.close()
        }
    }

    @Test
    fun `a call that fails to join is recorded on its session as failed and never attached`() =
        onRouter { _, agents, scope ->
            val made = CopyOnWriteArrayList<VoiceSession>()
            val state =
                VoiceState.createInternal(scope) {
                    VoiceSession.resume(ContextWrapper(null), agents, "s1").also { made += it }
                }

            state.start()
            // With no Stream key the join fails.
            withTimeout(5.seconds) { state.phase.first { it == CallConnectionState.Failed } }
            val session = made.single().session
            until { session.voiceCalls.value.isNotEmpty() }

            val record = session.voiceCalls.value.single()
            assertEquals(VoiceCallRecord.Outcome.Failed, record.outcome)
            assertNull(record.duration)
            assertNull(session.activeCall.value)
            assertNull(state.connectedAt.value)
            state.close()
        }

    @Test
    fun `the dot shows what the agent put in the chat until it is opened, and goes on hanging up`() =
        onRouter { router, agents, scope ->
            val state =
                VoiceState.createInternal(scope) {
                    VoiceSession.resume(ContextWrapper(null), agents, "s1")
                }
            state.start()
            // Failed once the join fails, by which time the turns from before the call are noted.
            withTimeout(5.seconds) { state.phase.first { it == CallConnectionState.Failed } }
            fun waiting(call: String, turn: String) =
                Script.Send(
                    """{"type":"tool_call.started","tool_call_id":"$call","tool":"pick_time","turn_id":"$turn","started_at":"2026-11-18T12:00:00Z","status":"waiting","duration_ms":0}"""
                )

            router.script.send(waiting("c1", "t1"))
            until { state.hasWaitingInChat.value }

            state.chatOpened()
            assertFalse(state.hasWaitingInChat.value)

            router.script.send(waiting("c2", "t2"))
            until { state.hasWaitingInChat.value }

            state.hangUp()
            assertFalse(state.hasWaitingInChat.value)
        }

    @Test
    fun `hanging up before the voice session is made records a cancelled call`() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        val held = CountDownLatch(1)
        val router =
            TestRouter().apply {
                answer = {
                    if (it.method == "POST" && it.path.endsWith("/voice")) {
                        asked.complete(Unit)
                        held.await(5, TimeUnit.SECONDS)
                        Reply(200, CALL_SESSION)
                    } else {
                        Reply(200, CHAT_SESSION)
                    }
                }
            }
        val agents = StreamAgents(url = router.url, customerId = "acme")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val chat = agents.sessions.resume("s1")
            val sessions = MutableStateFlow<AgentSession?>(null)
            val state = VoiceState.forSession(scope, sessions, ContextWrapper(null))
            state.start()
            sessions.value = chat
            // The agent is being put on the call: no voice session yet and no on_call event yet.
            withTimeout(5.seconds) { asked.await() }
            sessions.value = null
            state.hangUp()
            held.countDown()

            until { chat.voiceCalls.value.isNotEmpty() }
            val deletes = router.requests.filter { it.method == "DELETE" }
            assertEquals("/v1/agents/sessions/s1/voice", deletes.single().path)
            val record = chat.voiceCalls.value.single()
            assertEquals(VoiceCallRecord.Outcome.Cancelled, record.outcome)
            assertNull(record.duration)
            state.close()
        } finally {
            held.countDown()
            scope.cancel()
            agents.close()
            router.close()
        }
    }

    @Test
    fun `hanging up declines the tool approval the call screen shows before leaving`() =
        onRouter { router, agents, scope ->
            val refund =
                AgentTool(
                    "issue_refund",
                    "Refund an order.",
                    approval = AgentTool.Approval("Refund it?"),
                ) {
                    "refunded"
                }
            val made = CopyOnWriteArrayList<VoiceSession>()
            // Started here, so leaving closes its socket.
            val state =
                VoiceState.createInternal(scope) {
                    VoiceSession.start(
                            ContextWrapper(null),
                            agents,
                            SessionOptions(tools = listOf(refund)),
                        )
                        .also { made += it }
                }

            state.start()
            until { made.isNotEmpty() && made.single().session.isConnected.value }
            router.script.send(
                Script.Send(
                    """{"type":"tool_call","id":"c1","name":"issue_refund","arguments":"{}","request_id":"r1","turn_id":"t1"}"""
                )
            )
            until { state.pendingApproval.value?.id == "c1" }

            state.hangUp()

            val frames = mutableListOf<JSONObject>()
            while (frames.none { it.optString("type") == "tool_result" }) {
                frames += JSONObject(router.nextSent())
            }
            val approval = frames.single { it.optString("type") == "tool_approval" }
            assertEquals("c1", approval.optString("tool_call_id"))
            assertFalse(approval.optBoolean("allowed", true))
            val result = frames.last()
            assertEquals("c1", result.optString("tool_call_id"))
            assertTrue(result.optString("error").contains("declined"), "$result")
            // Both reached the router on the socket the leave then closes.
            until { router.socketsClosed.isNotEmpty() }
        }

    @Test
    fun `hanging up leaves the original conversation after the chat changes`() {
        onRouter { router, agents, scope ->
            val api = agents.sessions
            val chat = api.resume("s1")
            val sessions = MutableStateFlow<AgentSession?>(chat)
            val state =
                VoiceState.forSession(
                    scope = scope,
                    session = sessions,
                    context = ContextWrapper(null),
                    signaling = VoiceSignaling.Piccolo,
                )
            state.start()
            val phase = state.phase
            until { phase.value == CallConnectionState.Failed }
            sessions.value = null
            state.hangUp()
            val requests = router.requests
            until {
                requests.any { request ->
                    request.method == "DELETE" && request.path == "/v1/agents/sessions/s1/voice"
                }
            }
        }
    }

    @Test
    fun `a chat whose voice start fails records a failed call on the chat`() =
        onRouter { router, agents, scope ->
            val chat = agents.sessions.resume("s1")
            router.script.send(Script.Close(1012, "the router is restarting"))
            until { chat.failure.value != null }
            val state =
                VoiceState.forSession(
                    scope,
                    MutableStateFlow<AgentSession?>(chat),
                    ContextWrapper(null),
                )

            state.start()

            until { chat.voiceCalls.value.isNotEmpty() }
            val record = chat.voiceCalls.value.single()
            assertEquals(VoiceCallRecord.Outcome.Failed, record.outcome)
            assertNull(record.duration)
            state.close()
        }

    @Test
    fun `a call of a tool that asks first, asked out loud, does not light the dot`() =
        onRouter { router, agents, scope ->
            val refund =
                AgentTool(
                    "issue_refund",
                    "Refund an order.",
                    approval = AgentTool.Approval("Refund it?"),
                ) {
                    "refunded"
                }
            val state =
                VoiceState.createInternal(scope) {
                    VoiceSession.resume(ContextWrapper(null), agents, "s1", listOf(refund))
                }
            state.start()
            withTimeout(5.seconds) { state.phase.first { it == CallConnectionState.Failed } }
            fun waiting(call: String, tool: String, turn: String) =
                Script.Send(
                    """{"type":"tool_call.started","tool_call_id":"$call","tool":"$tool","turn_id":"$turn","started_at":"2026-11-18T12:00:00Z","status":"waiting","duration_ms":0}"""
                )

            // On a call the router starts it waiting and sends it only once the person says yes.
            router.script.send(waiting("c1", "issue_refund", "t1"))
            delay(300)
            assertFalse(state.hasWaitingInChat.value, "a call asked out loud lit the dot")

            router.script.send(waiting("c2", "pick_time", "t2"))
            until { state.hasWaitingInChat.value }
            state.close()
        }

    @Test
    fun `a hang-up is recorded when it was asked for, not when leaving finished`() =
        onRouter { _, agents, scope ->
            val chat = agents.sessions.resume("s1")
            val creating = CompletableDeferred<Unit>()
            val state =
                VoiceState.createInternal(
                    scope,
                    conversation = { chat },
                    // As a slow stopVoice(): leaving takes a while after the person hung up.
                    onLeave = { delay(3.seconds) },
                ) {
                    creating.complete(Unit)
                    awaitCancellation()
                }

            state.start()
            withTimeout(5.seconds) { creating.await() }
            val hungUpAt = Clock.System.now()
            state.hangUp()

            until(seconds = 10) { chat.voiceCalls.value.isNotEmpty() }
            val endedAt = chat.voiceCalls.value.single().endedAt
            assertTrue(
                endedAt - hungUpAt < 1.seconds,
                "recorded ${endedAt - hungUpAt} after the hang-up",
            )
        }

    @Test
    fun `hanging up leaves an approval the chat asked for before the call to the chat`() =
        onRouter { router, agents, scope ->
            val refund =
                AgentTool(
                    "issue_refund",
                    "Refund an order.",
                    approval = AgentTool.Approval("Refund it?"),
                ) {
                    "refunded"
                }
            val state =
                VoiceState.createInternal(scope) {
                    val voice =
                        VoiceSession.start(
                            ContextWrapper(null),
                            agents,
                            SessionOptions(tools = listOf(refund)),
                        )
                    // Asked in the chat before the call was handed over.
                    until { voice.session.isConnected.value }
                    router.script.send(
                        Script.Send(
                            """{"type":"tool_call","id":"c0","name":"issue_refund","arguments":"{}","request_id":"r0","turn_id":"t0"}"""
                        )
                    )
                    until { voice.session.approvals.value.isNotEmpty() }
                    voice
                }

            state.start()
            until { state.pendingApproval.value?.id == "c0" }

            state.hangUp()

            until { router.socketsClosed.isNotEmpty() }
            val frames = generateSequence { router.sent.tryReceive().getOrNull() }.toList()
            assertTrue(
                frames.none { JSONObject(it).optString("type") == "tool_approval" },
                "declined: $frames",
            )
        }

    /** Runs [test] against a router answering every request with a session on a call. */
    private fun onRouter(test: suspend (TestRouter, StreamAgents, CoroutineScope) -> Unit) =
        runBlocking {
            val router = TestRouter().apply { answer = { Reply(200, CALL_SESSION) } }
            val agents = StreamAgents(url = router.url, customerId = "acme")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                test(router, agents, scope)
            } finally {
                scope.cancel()
                agents.close()
                router.close()
            }
        }
}

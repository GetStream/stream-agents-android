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
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.TokenProvider
import io.getstream.agents.android.core.User
import io.getstream.agents.android.voice.internal.VoiceTransports
import io.getstream.agents.android.voice.transport.VoiceTransport
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

private const val VOICE_SESSION =
    """{"id":"s1","call_id":"s1","call_type":"agent","user_id":"john","agent_id":"a1","state":"live","modality":"voice","created_at":"2026-09-24T04:03:19Z","text":false}"""

/**
 * Joins and leaves that overlap, caught at the first thing [VoiceSession.join] waits for: the token
 * the call is joined with, which the gate holds until the test lets it go. It lets go by failing,
 * since a token let through would join a call on Stream.
 */
class VoiceSessionTest {
    private val router = TestRouter().apply { answer = { Reply(200, VOICE_SESSION) } }
    private val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")
    private val gate = TokenGate()

    /** Where the joins run, so one held at the gate holds its own job rather than the test. */
    private val joins = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        agents.setUser(User("john"), gate)
    }

    @AfterTest
    fun stop() {
        gate.fail()
        joins.cancel()
        agents.close()
        router.close()
    }

    @Test
    fun `voice factories build a session without making a call`() {
        runBlocking {
            val made = FakeTransport.calls.get()
            val context = ContextWrapper(null)
            val resumed = VoiceSession.resume(context, agents, "s1")
            val chat = resumed.session
            VoiceSession.of(context, chat).leave()
            val handed = VoiceSession.of(context, chat)
            assertNull(handed.agentLevel())
            assertNull(handed.personLevel())
            handed.leave()
            resumed.leave()

            VoiceSession.start(context, agents).leave()
            assertEquals(made, FakeTransport.calls.get())
        }
    }

    @Test
    fun `a transport that needs the microphone alone shares it with no other call`() = runBlocking {
        agents.setUser(User("john"), "token")
        val chat = agents.sessions.resume("s1")
        for (first in listOf(true, false)) {
            for (second in listOf(true, false)) {
                checkCapture(chat, first, second)
            }
        }
        chat.close()
    }

    private suspend fun checkCapture(chat: AgentSession, first: Boolean, second: Boolean) {
        val one = TestVoiceDevice(FakeTransport(needsMicrophoneAlone = first))
        val two = TestVoiceDevice(FakeTransport(needsMicrophoneAlone = second))
        val owner = one.voice(chat)
        val other = two.voice(chat)
        try {
            owner.join()
            assertNull(owner.failure.value)
            other.join()
            if (first || second) {
                val failure = assertIs<AgentsException.Configuration>(other.failure.value)
                assertTrue(failure.message.orEmpty().contains("microphone to itself"))
                assertFalse(two.running)
                owner.leave()
                other.join()
            }
            assertNull(other.failure.value)
            assertTrue(two.running)
        } finally {
            owner.leave()
            other.leave()
        }
        assertFalse(one.running || two.running)
    }

    @Test
    fun `a call waits for the one that is leaving to let go of the microphone`() = runBlocking {
        for ((first, second) in exclusivePairs) {
            handover(first, second) { one, other, gate ->
                val joining = joins.launch { other.join() }
                delay(200.milliseconds)
                assertTrue(joining.isActive, "$first to $second")
                assertNull(other.failure.value)
                gate.countDown()
                withTimeout(5.seconds) { joining.join() }
                assertNull(other.failure.value)
                until { other.isJoined.value }
                assertFalse(one.running)
            }
        }
    }

    @Test
    fun `leaving or cancelling ends the wait for the microphone at once`() = runBlocking {
        for (cancel in listOf(false, true)) {
            handover(true, true) { _, other, _ ->
                val joining = joins.launch { other.join() }
                delay(100.milliseconds)
                assertTrue(joining.isActive)
                if (cancel) joining.cancel() else other.leave()
                withTimeout(2.seconds) { joining.join() }
                assertNull(other.failure.value)
                assertFalse(other.isJoined.value)
            }
        }
    }

    @Test
    fun `a leave that never finishes is waited for only so long`() = runBlocking {
        handover(true, true, limitMs = 300) { _, other, _ ->
            val joining = joins.launch { other.join() }
            delay(100.milliseconds)
            assertTrue(joining.isActive)
            withTimeout(5.seconds) { joining.join() }
            val failure = assertIs<AgentsException.Configuration>(other.failure.value)
            assertTrue(failure.message.orEmpty().contains("microphone to itself"))
        }
    }

    @Test
    fun `a call about to be left is waited for too`() = runBlocking {
        agents.setUser(User("john"), "token")
        val chat = agents.sessions.resume("s1")
        val owner = device(alone = true).voice(chat)
        val other = device(alone = true).voice(chat)
        try {
            owner.join()
            owner.expectLeave()
            val joining = joins.launch { other.join() }
            delay(200.milliseconds)
            assertTrue(joining.isActive)
            owner.leave()
            withTimeout(5.seconds) { joining.join() }
            until { other.isJoined.value }
        } finally {
            owner.leave()
            other.leave()
            chat.close()
        }
    }

    /** Whether each of two calls needs the microphone alone, where they cannot share it. */
    private val exclusivePairs = listOf(true to true, false to true, true to false)

    private fun device(alone: Boolean) =
        TestVoiceDevice(FakeTransport(needsMicrophoneAlone = alone))

    /** Runs [check] while a joined [first] call is held in the middle of leaving. */
    private suspend fun handover(
        first: Boolean,
        second: Boolean,
        limitMs: Long = 10_000,
        check: suspend (TestVoiceDevice, VoiceSession, CountDownLatch) -> Unit,
    ) {
        agents.setUser(User("john"), "token")
        val chat = agents.sessions.resume("s1")
        val gate = CountDownLatch(1)
        val one = device(first).apply { stopGate = gate }
        val two = device(second).apply { handoverLimitMs = limitMs }
        val owner = one.voice(chat)
        val other = two.voice(chat)
        try {
            owner.join()
            assertNull(owner.failure.value)
            joins.launch { owner.leave() }
            until { !owner.isJoined.value }
            check(one, other, gate)
        } finally {
            gate.countDown()
            owner.leave()
            other.leave()
            chat.close()
        }
        assertFalse(one.running || two.running)
    }

    @Test
    fun `a join without a transport says so and starts nothing`() = runBlocking {
        agents.setUser(User("john"), "token")
        val device =
            object : TestVoiceDevice(FakeTransport()) {
                override val transport: VoiceTransport
                    get() = VoiceTransports.load(object : ClassLoader(null) {})
            }
        val voice = device.voice(agents.sessions.resume("s1"))

        voice.join()

        val failure = assertIs<AgentsException.Configuration>(voice.failure.value)
        assertTrue(failure.message.orEmpty().contains("stream-agents-android-voice-webrtc"))
        assertFalse(device.running)
        voice.leave()
    }

    @Test
    fun `a join while one is under way returns at once`() = runBlocking {
        val voice = attach()
        val first = joins.launch { voice.join() }
        assertTrue(eventually { gate.asked.get() == 1 })

        val second = joins.launch { voice.join() }
        val returned = finishes(second)
        gate.fail()
        first.join()
        second.join()

        assertTrue(returned)
        assertEquals(1, gate.asked.get())
        assertFalse(voice.isJoined.value)
        assertIs<Refused>(assertIs<AgentsException.Transport>(voice.failure.value).cause)
        voice.session.close()
    }

    @Test
    fun `leaving while a join is under way leaves it with nothing joined or failed`() =
        runBlocking {
            val voice = attach()
            val joining = joins.launch { voice.join() }
            assertTrue(eventually { gate.asked.get() == 1 })

            voice.leave()
            gate.fail()
            joining.join()

            assertFalse(voice.isJoined.value)
            assertNull(voice.failure.value)
            assertFalse(voice.isCameraEnabled.value)
            voice.session.close()
        }

    /** A call left is over: the glow rests rather than showing the call connecting again. */
    @Test
    fun `the glow is idle once the call is left, not connecting`() = runBlocking {
        val voice = attach()
        assertEquals(
            VoiceAgentState.Connecting,
            withTimeoutOrNull(5.seconds) { voice.agentState.first() },
        )

        voice.leave()

        assertNull(voice.failure.value)
        assertEquals(
            VoiceAgentState.Idle,
            withTimeoutOrNull(5.seconds) {
                voice.agentState.first { it != VoiceAgentState.Connecting }
            },
        )
        voice.session.close()
    }

    @Test
    fun `voice agent state maps speakers and conversation states`() {
        val idle = SessionSocketState.State.Idle
        assertEquals(VoiceAgentState.Connecting, voiceAgentState(false, false, emptyList(), idle))
        assertEquals(
            VoiceAgentState.Speaking,
            voiceAgentState(false, true, listOf(true, false), idle),
        )
        assertEquals(VoiceAgentState.Listening, voiceAgentState(false, true, listOf(true), idle))
        assertEquals(
            VoiceAgentState.Listening,
            voiceAgentState(false, true, emptyList(), SessionSocketState.State.Listening),
        )
        assertEquals(
            VoiceAgentState.Thinking,
            voiceAgentState(false, true, emptyList(), SessionSocketState.State.Responding),
        )
        assertEquals(
            VoiceAgentState.Thinking,
            voiceAgentState(false, true, emptyList(), SessionSocketState.State.Working(emptyList())),
        )
        assertEquals(VoiceAgentState.Idle, voiceAgentState(false, true, emptyList(), idle))
        assertEquals(
            VoiceAgentState.Idle,
            voiceAgentState(true, true, listOf(false), SessionSocketState.State.Responding),
        )
        assertEquals(VoiceAgentState.Idle, voiceAgentState(true, false, emptyList(), idle))
    }

    /** A microphone with none selected yet says nothing, so the mute set before it stays. */
    @Test
    fun `a join after leaving asks for nothing`() = runBlocking {
        val voice = attach()
        voice.leave()

        val joining = joins.launch { voice.join() }
        val returned = finishes(joining)
        gate.fail()
        joining.join()

        assertTrue(returned)
        assertEquals(0, gate.asked.get())
        assertFalse(voice.isJoined.value)
        assertIs<AgentsException.Configuration>(
            voice.failure.value,
            "a join after leaving said nothing",
        )
        voice.session.close()
    }

    @Test
    fun `a join that failed can be tried again`() = runBlocking {
        val voice = attach()
        val first = joins.launch { voice.join() }
        assertTrue(eventually { gate.asked.get() == 1 })
        gate.fail()
        first.join()
        assertIs<Refused>(assertIs<AgentsException.Transport>(voice.failure.value).cause)

        val again = joins.launch { voice.join() }
        val askedAgain = eventually { gate.asked.get() == 2 }
        gate.fail()
        again.join()

        assertTrue(askedAgain)
        assertFalse(voice.isJoined.value)
        voice.session.close()
    }

    @Test
    fun `a mute set before joining is kept, through a join that failed too`() = runBlocking {
        val voice = attach()

        voice.setMuted(true)
        assertTrue(voice.isMuted.value, "a mute before joining was dropped")

        val joining = joins.launch { voice.join() }
        assertTrue(eventually { gate.asked.get() == 1 })
        gate.fail()
        joining.join()

        assertTrue(voice.isMuted.value)
        voice.setMuted(false)
        assertFalse(voice.isMuted.value)
        voice.session.close()
    }

    @Test
    fun `leaving a voice session this device attached to lets go of its session without stopping it`() =
        runBlocking {
            val voice = attach()
            assertTrue(voice.session.isConnected.value)

            voice.leave()

            assertFalse(
                voice.session.isConnected.value,
                "the attached session still watches after leaving",
            )
            assertTrue(eventually { router.socketsClosed.isNotEmpty() })
            assertNull(
                router.sent.tryReceive().getOrNull(),
                "leaving an attached session told the router to close it",
            )
            assertEquals(
                emptyList(),
                router.requests.filter { it.path.endsWith("/stop") }.map { it.path },
            )
        }

    @Test
    fun `a voice session on a chat's own session leaves the call only, and ending it closes the chat`() =
        runBlocking {
            val chat = agents.sessions.resume("s1")
            val voice = VoiceSession.of(ContextWrapper(null), chat)

            voice.leave()

            assertTrue(chat.isConnected.value, "leaving the call let go of the chat's session")
            delay(200)
            assertEquals(emptyList(), router.socketsClosed.toList())
            assertNull(
                router.sent.tryReceive().getOrNull(),
                "leaving the call told the router to close the chat",
            )
            router.script.send(
                Script.Send("""{"type":"heard","turn_id":"p1","text":"Still here?"}""")
            )
            assertTrue(eventually { chat.socketState.value.turns.any { it.text == "Still here?" } })

            VoiceSession.of(ContextWrapper(null), chat).end()

            assertFalse(chat.isConnected.value)
            assertTrue(router.nextSent().contains("\"close\""), "ending did not close the session")
        }

    @Test
    fun `a chat held in writing has no call to join`() =
        runBlocking<Unit> {
            router.answer = {
                Reply(200, VOICE_SESSION.replace("\"call_id\":\"s1\"", "\"call_id\":\"\""))
            }
            val chat = agents.sessions.resume("s1", start = false)

            assertFailsWith<AgentsException.Configuration> {
                VoiceSession.of(ContextWrapper(null), chat)
            }
            chat.close()
        }

    @Test
    fun `leaving or ending with the router out of reach does not throw, and leaves for good`() =
        runBlocking {
            for (ending in listOf<suspend (VoiceSession) -> Unit>({ it.leave() }, { it.end() })) {
                val voice = VoiceSession.start(ContextWrapper(null), agents)
                router.script.send(Script.Close(1012, "the router is restarting"))
                assertTrue(eventually { voice.session.failure.value != null })
                router.answer = { Reply(hangUp = true) }

                ending(voice)

                voice.join()
                assertTrue(
                    voice.failure.value?.message.orEmpty().contains("has left its call"),
                    "${voice.failure.value}",
                )
                router.answer = { Reply(200, VOICE_SESSION) }
            }
        }

    /**
     * Its flows that run from the start hold nothing outside it: a voice session left is garbage
     * once the app lets go of it, while the chat it was on, which stays, is still followed.
     */
    @Test
    fun `a voice session left is not kept by the chat it was on, nor by its own flows`() =
        runBlocking {
            val chat = agents.sessions.resume("s1")
            assertTrue(eventually { chat.isConnected.value })

            val left = leftVoiceOn(chat)

            assertTrue(collected(left), "a voice session left on a chat is still held")
            assertTrue(chat.isConnected.value)
            chat.close()
        }

    @Test
    fun `a voice session of its own that was left is not kept`() = runBlocking {
        val left = leftVoice()

        assertTrue(collected(left), "a voice session left is still held")
    }

    /** A voice session on [chat], read, watched and left, which nothing here still refers to. */
    private suspend fun leftVoiceOn(chat: AgentSession): WeakReference<VoiceSession> {
        val voice = VoiceSession.of(ContextWrapper(null), chat)
        // Read and collected, so everything that starts lazily has started.
        assertFalse(voice.isJoined.value)
        assertFalse(voice.isAgentSpeaking.value)
        assertFalse(voice.isPersonSpeaking.value)
        withTimeoutOrNull(5.seconds) { voice.agentState.first() }
        voice.leave()
        return WeakReference(voice)
    }

    private suspend fun leftVoice(): WeakReference<VoiceSession> {
        val voice = attach()
        assertFalse(voice.isAgentSpeaking.value)
        withTimeoutOrNull(5.seconds) { voice.agentState.first() }
        voice.leave()
        return WeakReference(voice)
    }

    /** Whether what [reference] held was collected within five seconds. */
    private suspend fun collected(reference: WeakReference<*>): Boolean = eventually {
        System.gc()
        reference.get() == null
    }

    /** A voice session on a session this device attached to, so leaving stops nothing. */
    private suspend fun attach(): VoiceSession =
        VoiceSession.resume(ContextWrapper(null), agents, "s1")

    /** Whether [job] finished within five seconds. */
    private suspend fun finishes(job: Job): Boolean =
        withTimeoutOrNull(5.seconds) { job.join() } != null

    /** Whether [done] came to hold within five seconds. */
    private suspend fun eventually(done: () -> Boolean): Boolean =
        withTimeoutOrNull(5.seconds) { while (!done()) delay(10) } != null
}

/** Holds every Stream token asked for until the test fails them, counting the asks. */
private class TokenGate : TokenProvider {
    val asked = AtomicInteger()
    private val waiting = CopyOnWriteArrayList<CompletableDeferred<String>>()

    override suspend fun token(): String {
        val token = CompletableDeferred<String>()
        waiting.add(token)
        asked.incrementAndGet()
        return token.await()
    }

    fun fail() {
        for (token in waiting) token.completeExceptionally(Refused())
    }
}

private class Refused : Exception("refused")

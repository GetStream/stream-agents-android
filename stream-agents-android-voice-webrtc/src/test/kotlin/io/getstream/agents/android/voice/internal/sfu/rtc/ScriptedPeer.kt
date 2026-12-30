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

package io.getstream.agents.android.voice.internal.sfu.rtc

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.IceServerDto
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * A peer connection with no WebRTC behind it, for the JVM. It offers what a real one would for what
 * it was given: an `m=audio` send-only section per audio track, with its mid and `a=msid`, and new
 * ICE credentials on an ICE restart. Its answer is [answer] verbatim. Remote candidates go through
 * the real [IceCandidateBuffer], and what it would have handed WebRTC is in [applied].
 */
internal class ScriptedPeer(
    /** What [createAnswer] gives. */
    var answer: String = MONO_ANSWER
) : PublisherPeer, SubscriberPeer {
    private val state = MutableStateFlow(IceState.NEW)
    private val candidates = Channel<String>(Channel.UNLIMITED)
    private val audio = Channel<RemoteAudioEvent>(Channel.UNLIMITED)
    private val buffer = IceCandidateBuffer()
    private var generation = 0

    /** The audio tracks added, in order. */
    val tracks: MutableList<LocalAudio> = CopyOnWriteArrayList()

    /** The local and remote descriptions, as set. */
    var local: Pair<SdpKind, String>? = null
        private set

    var remote: Pair<SdpKind, String>? = null
        private set

    /** The remote candidates WebRTC would now hold, in the order it got them. */
    val applied: MutableList<IceCandidateInit> = CopyOnWriteArrayList()

    /** While set and not complete, every offer waits for it. [offering] says one is waiting. */
    @Volatile var holdOffers: CompletableDeferred<Unit>? = null

    @Volatile
    var offering: Boolean = false
        private set

    /** When set, the next description set fails as WebRTC would, with this reason. */
    var failNextSet: String? = null

    /**
     * When set, the next remote description blocks its thread until this opens, as a call into
     * WebRTC that cannot be cancelled does. [inWebRtc] says when it got there.
     */
    @Volatile var holdNextRemote: CountDownLatch? = null
    val inWebRtc = CountDownLatch(1)

    /** Whether the peer was closed while a call into it was running, which crashes a real one. */
    @Volatile
    var closedWhileBusy: Boolean = false
        private set

    @Volatile private var busy = false

    var closed: Boolean = false
        private set

    override val iceState: StateFlow<IceState> = state

    override val localCandidates: Flow<String> = candidates.receiveAsFlow()

    override val remoteAudio: Flow<RemoteAudioEvent> = audio.receiveAsFlow()

    override fun addAudio(track: LocalAudio) {
        tracks += track
    }

    override suspend fun createOffer(iceRestart: Boolean): String {
        holdOffers?.let { gate ->
            offering = true
            gate.await()
            offering = false
        }
        if (iceRestart) generation++
        return offer(tracks, "ufrag$generation")
    }

    override suspend fun createAnswer(): String = answer

    override suspend fun setLocal(kind: SdpKind, sdp: String) {
        failIfAsked()
        local = kind to sdp
    }

    override suspend fun setRemote(kind: SdpKind, sdp: String) {
        holdNextRemote?.let { gate ->
            holdNextRemote = null
            busy = true
            inWebRtc.countDown()
            gate.await()
            busy = false
        }
        failIfAsked()
        remote = kind to sdp
        applied += buffer.remoteDescriptionSet()
    }

    override suspend fun addRemoteCandidate(json: String) {
        val candidate = IceCandidates.decode(json) ?: return
        buffer.add(candidate)?.let { applied += it }
    }

    override fun close() {
        if (busy) closedWhileBusy = true
        closed = true
        state.value = IceState.CLOSED
    }

    /** As WebRTC reporting a new ICE connection state. */
    fun ice(state: IceState) {
        this.state.value = state
    }

    /** As WebRTC gathering a local candidate. */
    fun gather(candidate: IceCandidateInit) {
        candidates.trySend(IceCandidates.encode(candidate))
    }

    /** As WebRTC reporting a remote stream's audio gone. */
    fun removeRemote(streamId: String) {
        audio.trySend(RemoteAudioEvent.Removed(streamId))
    }

    private fun failIfAsked() {
        failNextSet?.let {
            failNextSet = null
            throw RtcException(it)
        }
    }

    companion object {
        fun offer(tracks: List<LocalAudio>, ufrag: String = "ufrag0"): String = buildString {
            append("v=0\r\no=- 1 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n")
            if (tracks.isNotEmpty()) {
                append("a=group:BUNDLE ${tracks.indices.joinToString(" ")}\r\n")
            }
            tracks.forEachIndexed { mid, track ->
                append("m=audio 9 UDP/TLS/RTP/SAVPF 111\r\n")
                append("c=IN IP4 0.0.0.0\r\n")
                append("a=ice-ufrag:$ufrag\r\n")
                append("a=mid:$mid\r\n")
                append("a=sendonly\r\n")
                append("a=msid:stream$mid ${track.trackId}\r\n")
                append("a=rtpmap:111 opus/48000/2\r\n")
                append("a=fmtp:111 minptime=10;useinbandfec=1\r\n")
            }
        }

        const val MONO_ANSWER: String =
            "v=0\r\no=- 3 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
                "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\na=recvonly\r\n" +
                "a=rtpmap:111 opus/48000/2\r\na=fmtp:111 minptime=10;useinbandfec=1\r\n"
    }
}

/** A microphone track with no WebRTC behind it. */
internal class FakeLocalAudio(override val trackId: String) : LocalAudio {
    override var isEnabled: Boolean = true
        private set

    override fun setEnabled(enabled: Boolean) {
        isEnabled = enabled
    }
}

/** A [PeerFactory] of [ScriptedPeer]s, which keeps what it built and the microphone's state. */
internal class ScriptedPeerFactory : PeerFactory {
    val publishers: MutableList<ScriptedPeer> = CopyOnWriteArrayList()
    val subscribers: MutableList<ScriptedPeer> = CopyOnWriteArrayList()
    var micMuted: Boolean = false
        private set

    var micSamples: ((ByteBuffer, Int, Int) -> Unit)? = null
        private set

    var disposed: Boolean = false
        private set

    private var tracks = 0

    /** The threads that asked this factory for anything, as a real one would load WebRTC on. */
    val builtOn: MutableSet<Thread> = ConcurrentHashMap.newKeySet()

    /**
     * What the publishers built from now on hold their offers for: see [ScriptedPeer.holdOffers].
     */
    @Volatile var holdPublisherOffers: CompletableDeferred<Unit>? = null

    override fun publisher(ice: List<IceServerDto>): PublisherPeer =
        ScriptedPeer().also {
            builtOn += Thread.currentThread()
            it.holdOffers = holdPublisherOffers
            publishers += it
        }

    override fun subscriber(ice: List<IceServerDto>): SubscriberPeer =
        ScriptedPeer().also {
            builtOn += Thread.currentThread()
            subscribers += it
        }

    /** The capabilities offer of a single audio transceiver, as the real factory makes. */
    override suspend fun throwawayOffer(publisher: Boolean): String =
        ScriptedPeer.offer(listOf(FakeLocalAudio("throwaway"))).let {
            builtOn += Thread.currentThread()
            if (publisher) it else it.replace("a=sendonly", "a=recvonly")
        }

    override fun localAudio(): LocalAudio {
        builtOn += Thread.currentThread()
        return FakeLocalAudio("track${tracks++}")
    }

    override fun setMicMuted(muted: Boolean) {
        builtOn += Thread.currentThread()
        micMuted = muted
    }

    override fun onMicSamples(listener: ((ByteBuffer, sampleRate: Int, channels: Int) -> Unit)?) {
        micSamples = listener
    }

    @Volatile private var recordingStarted: (() -> Unit)? = null

    override fun onRecordingStarted(listener: (() -> Unit)?) {
        recordingStarted = listener
    }

    /** As the audio device starting to record. */
    fun startRecording() {
        recordingStarted?.invoke()
    }

    override fun dispose() {
        disposed = true
    }
}

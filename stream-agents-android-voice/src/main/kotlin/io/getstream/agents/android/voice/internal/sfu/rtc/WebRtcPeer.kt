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

package io.getstream.agents.android.voice.internal.sfu.rtc

import io.getstream.agents.android.voice.internal.sfu.coordinator.IceServerDto
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.webrtc.AddIceObserver
import org.webrtc.AudioTrack
import org.webrtc.DataChannel
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.MediaStreamTrack
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.RtpTransceiver
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription

/**
 * [RtcPeer] over a WebRTC `PeerConnection`, unified plan, one bundle. Audio only: the only
 * transceivers ever added are audio ones.
 *
 * Every channel is made before the connection, since WebRTC calls the observer from its own thread
 * as soon as the connection exists.
 *
 * [close] frees the native connection, and a call into a freed one crashes the process rather than
 * throwing. So every call into it goes through [open], which holds the lock [close] takes and
 * throws [RtcException] once the peer is closed. WebRTC's own callbacks never take that lock:
 * freeing the connection waits for them.
 */
internal open class WebRtcPeer(factory: PeerConnectionFactory, ice: List<IceServerDto>) :
    RtcPeer, PeerConnection.Observer {
    private val connectionState = MutableStateFlow(IceState.NEW)
    private val candidates = Channel<String>(Channel.UNLIMITED)
    protected val renegotiation: Channel<Unit> = Channel(Channel.CONFLATED)
    protected val audio: Channel<RemoteAudioEvent> = Channel(Channel.UNLIMITED)
    private val remoteStreams = ConcurrentHashMap<String, String>()
    private val buffer = IceCandidateBuffer()
    private val remote = Mutex()
    private val closed = AtomicBoolean(false)
    private val lock = Any()

    private val connection: PeerConnection =
        factory.createPeerConnection(configuration(ice), this)
            ?: throw RtcException("WebRTC could not create a peer connection.")

    /** Runs [call] on the connection, or throws [RtcException] when the peer is closed. */
    protected fun <T> open(call: (PeerConnection) -> T): T =
        synchronized(lock) {
            if (closed.get()) throw RtcException("The peer connection is closed.")
            call(connection)
        }

    override val iceState: StateFlow<IceState> = connectionState.asStateFlow()

    override val localCandidates: Flow<String> = candidates.receiveAsFlow()

    override suspend fun createOffer(iceRestart: Boolean): String = create { connection, observer ->
        connection.createOffer(observer, if (iceRestart) RESTART else DEFAULT)
    }

    override suspend fun createAnswer(): String = create { connection, observer ->
        connection.createAnswer(observer, DEFAULT)
    }

    override suspend fun setLocal(kind: SdpKind, sdp: String) {
        set { connection, observer ->
            connection.setLocalDescription(observer, SessionDescription(kind.webrtc(), sdp))
        }
    }

    override suspend fun setRemote(kind: SdpKind, sdp: String) {
        remote.withLock {
            set { connection, observer ->
                connection.setRemoteDescription(observer, SessionDescription(kind.webrtc(), sdp))
            }
            buffer.remoteDescriptionSet().forEach(::add)
        }
    }

    override suspend fun addRemoteCandidate(json: String) {
        val candidate = IceCandidates.decode(json) ?: return
        remote.withLock { buffer.add(candidate)?.let(::add) }
    }

    /** Adds an audio transceiver with nothing to send, as a capabilities offer needs. */
    fun addAudioTransceiver(direction: RtpTransceiver.RtpTransceiverDirection) {
        open { connection ->
            connection.addTransceiver(
                MediaStreamTrack.MediaType.MEDIA_TYPE_AUDIO,
                RtpTransceiver.RtpTransceiverInit(direction),
            )
        }
    }

    override fun close() {
        synchronized(lock) {
            if (!closed.compareAndSet(false, true)) return
            connection.dispose()
        }
        connectionState.value = IceState.CLOSED
        candidates.close()
        renegotiation.close()
        audio.close()
    }

    private fun add(candidate: IceCandidateInit) {
        open { connection ->
            connection.addIceCandidate(
                IceCandidate(candidate.sdpMid, candidate.sdpMLineIndex, candidate.candidate),
                object : AddIceObserver {
                    override fun onAddSuccess() = Unit

                    override fun onAddFailure(error: String?) {
                        rtcWarn("WebRTC refused a remote ICE candidate.")
                    }
                },
            )
        }
    }

    private suspend fun create(call: (PeerConnection, SdpObserver) -> Unit): String =
        suspendCancellableCoroutine { continuation ->
            started(continuation, call) {
                object : Observed() {
                    override fun onCreateSuccess(description: SessionDescription?) {
                        if (description != null) continuation.resume(description.description)
                        else continuation.resumeWithException(RtcException("No description."))
                    }

                    override fun onCreateFailure(error: String?) {
                        continuation.resumeWithException(RtcException(error.orEmpty()))
                    }
                }
            }
        }

    private suspend fun set(call: (PeerConnection, SdpObserver) -> Unit) {
        suspendCancellableCoroutine { continuation ->
            started(continuation, call) {
                object : Observed() {
                    override fun onSetSuccess() {
                        continuation.resume(Unit)
                    }

                    override fun onSetFailure(error: String?) {
                        continuation.resumeWithException(RtcException(error.orEmpty()))
                    }
                }
            }
        }
    }

    /** Hands WebRTC [call] with its [observer], or fails [continuation] when the peer is closed. */
    private fun started(
        continuation: CancellableContinuation<*>,
        call: (PeerConnection, SdpObserver) -> Unit,
        observer: () -> SdpObserver,
    ) {
        try {
            open { connection -> call(connection, observer()) }
        } catch (e: RtcException) {
            continuation.resumeWithException(e)
        }
    }

    // PeerConnection.Observer

    override fun onIceCandidate(candidate: IceCandidate?) {
        candidate ?: return
        candidates.trySend(
            IceCandidates.encode(
                IceCandidateInit(candidate.sdpMid, candidate.sdpMLineIndex, candidate.sdp)
            )
        )
    }

    override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {
        state ?: return
        if (closed.get()) return
        connectionState.value =
            when (state) {
                PeerConnection.IceConnectionState.NEW -> IceState.NEW
                PeerConnection.IceConnectionState.CHECKING -> IceState.CHECKING
                PeerConnection.IceConnectionState.CONNECTED -> IceState.CONNECTED
                PeerConnection.IceConnectionState.COMPLETED -> IceState.COMPLETED
                PeerConnection.IceConnectionState.DISCONNECTED -> IceState.DISCONNECTED
                PeerConnection.IceConnectionState.FAILED -> IceState.FAILED
                PeerConnection.IceConnectionState.CLOSED -> IceState.CLOSED
            }
    }

    override fun onRenegotiationNeeded() {
        renegotiation.trySend(Unit)
    }

    override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {
        receiver ?: return
        val track = receiver.track()
        if (track !is AudioTrack) {
            rtcWarn("A remote track that is not audio was ignored.")
            return
        }
        val streamId = streams?.firstOrNull()?.id ?: return
        track.setEnabled(true)
        remoteStreams[receiver.id()] = streamId
        audio.trySend(RemoteAudioEvent.Added(streamId, track))
    }

    override fun onRemoveTrack(receiver: RtpReceiver?) {
        val streamId = receiver?.let { remoteStreams.remove(it.id()) } ?: return
        audio.trySend(RemoteAudioEvent.Removed(streamId))
    }

    override fun onSignalingChange(state: PeerConnection.SignalingState?) = Unit

    override fun onIceConnectionReceivingChange(receiving: Boolean) = Unit

    override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) = Unit

    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) = Unit

    override fun onAddStream(stream: MediaStream?) = Unit

    override fun onRemoveStream(stream: MediaStream?) = Unit

    override fun onDataChannel(channel: DataChannel?) = Unit

    private abstract class Observed : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription?) = Unit

        override fun onSetSuccess() = Unit

        override fun onCreateFailure(error: String?) = Unit

        override fun onSetFailure(error: String?) = Unit
    }

    private companion object {
        val DEFAULT =
            MediaConstraints().apply {
                optional.add(MediaConstraints.KeyValuePair("DtlsSrtpKeyAgreement", "true"))
            }

        val RESTART =
            MediaConstraints().apply {
                mandatory.add(MediaConstraints.KeyValuePair("IceRestart", "true"))
                optional.add(MediaConstraints.KeyValuePair("DtlsSrtpKeyAgreement", "true"))
            }

        fun configuration(ice: List<IceServerDto>) =
            PeerConnection.RTCConfiguration(
                    ice.map {
                        PeerConnection.IceServer.builder(it.urls)
                            .setUsername(it.username)
                            .setPassword(it.password)
                            .createIceServer()
                    }
                )
                .apply {
                    sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
                    bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
                }

        fun SdpKind.webrtc() =
            when (this) {
                SdpKind.OFFER -> SessionDescription.Type.OFFER
                SdpKind.ANSWER -> SessionDescription.Type.ANSWER
            }
    }
}

/** The publisher's connection: one send-only audio transceiver for the microphone. */
internal class WebRtcPublisherPeer(factory: PeerConnectionFactory, ice: List<IceServerDto>) :
    WebRtcPeer(factory, ice), PublisherPeer {
    override val renegotiationNeeded: Flow<Unit> = renegotiation.receiveAsFlow()

    override fun addAudio(track: LocalAudio) {
        require(track is WebRtcLocalAudio) { "Only a track from the same factory can be sent." }
        open { connection ->
            connection.addTransceiver(
                track.track,
                RtpTransceiver.RtpTransceiverInit(
                    RtpTransceiver.RtpTransceiverDirection.SEND_ONLY,
                    listOf(track.streamId),
                ),
            )
        }
    }
}

/** The subscriber's connection: it answers the SFU's offers and receives remote audio. */
internal class WebRtcSubscriberPeer(factory: PeerConnectionFactory, ice: List<IceServerDto>) :
    WebRtcPeer(factory, ice), SubscriberPeer {
    override val remoteAudio: Flow<RemoteAudioEvent> = audio.receiveAsFlow()
}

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

import android.content.Context
import android.media.AudioAttributes
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.IceServerDto
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import org.webrtc.MediaConstraints
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpTransceiver
import org.webrtc.audio.JavaAudioDeviceModule

/**
 * The [PeerFactory] of one call over the audio-only WebRTC build: a `PeerConnectionFactory` with a
 * `JavaAudioDeviceModule` (hardware echo cancellation and noise suppression where the device has
 * them, stereo playout, voice-communication usage) and no video encoder, decoder or EGL context.
 *
 * Nothing native is touched until the first peer or track is asked for, and [dispose] frees it all.
 */
internal class RtcFactory(context: Context) : PeerFactory {
    private val context = context.applicationContext ?: context
    private val tracks = CopyOnWriteArrayList<WebRtcLocalAudio>()
    private val disposed = AtomicBoolean(false)

    @Volatile private var micSamples: ((ByteBuffer, Int, Int) -> Unit)? = null
    @Volatile private var recordingStarted: (() -> Unit)? = null

    /** The mute last asked for, put on the audio device again each time it starts recording. */
    @Volatile private var micMuted = false

    private val audioDeviceLazy = lazy {
        JavaAudioDeviceModule.builder(this.context)
            .setUseHardwareAcousticEchoCanceler(true)
            .setUseHardwareNoiseSuppressor(true)
            .setUseStereoOutput(true)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setSamplesReadyCallback { samples ->
                micSamples?.invoke(
                    ByteBuffer.wrap(samples.data),
                    samples.sampleRate,
                    samples.channelCount,
                )
            }
            .setAudioRecordStateCallback(
                object : JavaAudioDeviceModule.AudioRecordStateCallback {
                    override fun onWebRtcAudioRecordStart() {
                        if (disposed.get()) return
                        // The recorder is new: it is given the mute again, whatever it kept.
                        audioDevice.setMicrophoneMute(micMuted)
                        recordingStarted?.invoke()
                    }

                    override fun onWebRtcAudioRecordStop() = Unit
                }
            )
            .setAudioRecordErrorCallback(
                object : JavaAudioDeviceModule.AudioRecordErrorCallback {
                    override fun onWebRtcAudioRecordInitError(message: String?) {
                        rtcWarn("The microphone could not be opened.")
                    }

                    override fun onWebRtcAudioRecordStartError(
                        code: JavaAudioDeviceModule.AudioRecordStartErrorCode?,
                        message: String?,
                    ) {
                        rtcWarn("The microphone could not start: $code.")
                    }

                    override fun onWebRtcAudioRecordError(message: String?) {
                        rtcWarn("The microphone failed while recording.")
                    }
                }
            )
            .setAudioTrackErrorCallback(
                object : JavaAudioDeviceModule.AudioTrackErrorCallback {
                    override fun onWebRtcAudioTrackInitError(message: String?) {
                        rtcWarn("Playout could not be opened.")
                    }

                    override fun onWebRtcAudioTrackStartError(
                        code: JavaAudioDeviceModule.AudioTrackStartErrorCode?,
                        message: String?,
                    ) {
                        rtcWarn("Playout could not start: $code.")
                    }

                    override fun onWebRtcAudioTrackError(message: String?) {
                        rtcWarn("Playout failed while playing.")
                    }
                }
            )
            .createAudioDeviceModule()
            .also {
                it.setMicrophoneMute(false)
                it.setSpeakerMute(false)
            }
    }

    private val audioDevice: JavaAudioDeviceModule by audioDeviceLazy

    private val factoryLazy = lazy {
        check(!disposed.get()) { "The call's WebRTC was already disposed." }
        initialize(context)
        PeerConnectionFactory.builder()
            .setAudioDeviceModule(audioDevice)
            .createPeerConnectionFactory()
    }

    private val factory: PeerConnectionFactory by factoryLazy

    override fun publisher(ice: List<IceServerDto>): PublisherPeer =
        WebRtcPublisherPeer(factory, ice)

    override fun subscriber(ice: List<IceServerDto>): SubscriberPeer =
        WebRtcSubscriberPeer(factory, ice)

    override suspend fun throwawayOffer(publisher: Boolean): String {
        val peer = WebRtcPeer(factory, emptyList())
        try {
            peer.addAudioTransceiver(
                if (publisher) RtpTransceiver.RtpTransceiverDirection.SEND_ONLY
                else RtpTransceiver.RtpTransceiverDirection.RECV_ONLY
            )
            return peer.createOffer()
        } finally {
            peer.close()
        }
    }

    override fun localAudio(): LocalAudio {
        val source = factory.createAudioSource(PROCESSING)
        val track = factory.createAudioTrack(UUID.randomUUID().toString(), source)
        return WebRtcLocalAudio(source, track, streamId = UUID.randomUUID().toString()).also {
            tracks += it
        }
    }

    override fun setMicMuted(muted: Boolean) {
        micMuted = muted
        if (!disposed.get()) audioDevice.setMicrophoneMute(muted)
    }

    override fun onRecordingStarted(listener: (() -> Unit)?) {
        recordingStarted = listener
    }

    override fun onMicSamples(listener: ((ByteBuffer, sampleRate: Int, channels: Int) -> Unit)?) {
        micSamples = listener
    }

    /** Frees the microphone tracks, the factory and the audio device. Close the peers first. */
    override fun dispose() {
        if (!disposed.compareAndSet(false, true)) return
        micSamples = null
        recordingStarted = null
        tracks.forEach { it.dispose() }
        tracks.clear()
        // Only what was built: a lazy never read has nothing native behind it.
        if (factoryLazy.isInitialized()) factory.dispose()
        if (audioDeviceLazy.isInitialized()) audioDevice.release()
    }

    private companion object {
        private var initialized = false

        /** WebRTC's software echo cancellation, gain control and noise suppression, all on. */
        val PROCESSING =
            MediaConstraints().apply {
                listOf(
                        "googEchoCancellation",
                        "googAutoGainControl",
                        "googHighpassFilter",
                        "googNoiseSuppression",
                        "googTypingNoiseDetection",
                    )
                    .forEach { optional.add(MediaConstraints.KeyValuePair(it, "true")) }
            }

        /** Once per process: it loads the native library. */
        @Synchronized
        fun initialize(context: Context) {
            if (initialized) return
            PeerConnectionFactory.initialize(
                PeerConnectionFactory.InitializationOptions.builder(context)
                    .createInitializationOptions()
            )
            initialized = true
        }
    }
}

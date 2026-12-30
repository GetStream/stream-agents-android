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

package io.getstream.agents.android.core.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.Backend
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.SDK_VERSION
import io.getstream.agents.android.core.StreamCredentials
import io.getstream.agents.android.core.described
import io.getstream.agents.android.core.warn
import io.getstream.android.core.api.StreamClient
import io.getstream.android.core.api.authentication.StreamTokenManager
import io.getstream.android.core.api.authentication.StreamTokenProvider
import io.getstream.android.core.api.log.StreamLogger
import io.getstream.android.core.api.log.StreamLoggerProvider
import io.getstream.android.core.api.model.StreamUser
import io.getstream.android.core.api.model.config.StreamClientSerializationConfig
import io.getstream.android.core.api.model.config.StreamComponentProvider
import io.getstream.android.core.api.model.config.StreamSocketConfig
import io.getstream.android.core.api.model.connection.StreamConnectionState
import io.getstream.android.core.api.model.exceptions.StreamEndpointException
import io.getstream.android.core.api.model.value.StreamApiKey
import io.getstream.android.core.api.model.value.StreamHttpClientInfoHeader
import io.getstream.android.core.api.model.value.StreamToken
import io.getstream.android.core.api.model.value.StreamUserId
import io.getstream.android.core.api.model.value.StreamWsUrl
import io.getstream.android.core.api.processing.StreamAggregatedEvent
import io.getstream.android.core.api.processing.StreamSingleFlightProcessor
import io.getstream.android.core.api.serialization.StreamEventSerialization
import io.getstream.android.core.api.socket.StreamWebSocketFactory
import io.getstream.android.core.api.socket.listeners.StreamClientListener
import io.getstream.android.core.api.subscribe.StreamSubscriptionManager
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * A connection to Stream Chat for [credentials]' user, on Stream's Android core: its socket
 * connected, and its requests sent through [backend]'s HTTP client, so they share the app's
 * connection pool, proxy and pinning.
 *
 * The token is [credentials]' first, then [Backend.refreshedStreamToken] for the one Stream
 * refused. With [video] the socket is connected for Stream Video too, so a call this device joins
 * can name it. Throws [AgentsException.ChatFailed] when Stream Chat refused the socket, and
 * [AgentsException.Transport] when it could not be reached.
 */
internal suspend fun openChat(
    context: Context,
    backend: Backend,
    credentials: StreamCredentials,
    video: Boolean,
): ChatConnection {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val held = AtomicReference(credentials.token)
    val unused = AtomicReference<String?>(credentials.token)
    val identity =
        coreIdentity(credentials) {
            unused.getAndSet(null)
                ?: backend.refreshedStreamToken(held.get()).also(held::set).ifEmpty {
                    throw AgentsException.ChatFailed("no token for Stream Chat could be had")
                }
        }
    val log = CoreLog()
    val singleFlight = StreamSingleFlightProcessor(scope)
    val tokenManager = StreamTokenManager(identity.user.id, identity.tokens, singleFlight)
    val header =
        StreamHttpClientInfoHeader.create(
            product = "stream-agents-kotlin",
            productVersion = "v$SDK_VERSION",
            os = "Android",
            apiLevel = Build.VERSION.SDK_INT,
            deviceModel = "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}",
        )
    val client =
        StreamClient(
            scope = scope,
            context = context.applicationContext,
            user = identity.user,
            tokenProvider = identity.tokens,
            products = if (video) listOf("chat", "video") else listOf("chat"),
            socketConfig =
                StreamSocketConfig.jwt(
                    url = StreamWsUrl.fromString(CHAT_SOCKET),
                    apiKey = identity.apiKey,
                    clientInfoHeader = header,
                ),
            serializationConfig = StreamClientSerializationConfig.default(Frames),
            components =
                StreamComponentProvider(
                    logProvider = log,
                    singleFlight = singleFlight,
                    tokenManager = tokenManager,
                    socketFactory =
                        StreamWebSocketFactory(backend.okHttp, log.taggedLogger("socket")),
                ),
        )
    val connected =
        try {
            client.connect()
        } catch (e: CancellationException) {
            scope.cancel()
            throw e
        }
    connected.exceptionOrNull()?.let { error ->
        scope.cancel()
        if (error is CancellationException) throw error
        val said = (error as? StreamEndpointException)?.apiError
        if (said == null && error.cause is IOException) throw AgentsException.Transport(error)
        throw AgentsException.ChatFailed(
            "Stream Chat refused the connection" +
                (said?.let { " (code ${it.code})" + it.message?.let { m -> ": $m" }.orEmpty() }
                    ?: ""),
            error,
        )
    }
    return ChatConnection(
        // Read once connected, so its connection id is there when this returns.
        socket = CoreSocket(client, scope),
        tokens = CoreTokens(tokenManager),
        http = backend.http(),
        apiKey = credentials.apiKey,
        client = header.rawValue,
        scope = scope,
        mayConnect = { foregroundWithNetwork(context.applicationContext) },
    )
}

/** What Stream's Android core is told the user, key and token are. */
private class CoreIdentity(
    val user: StreamUser,
    val apiKey: StreamApiKey,
    val tokens: StreamTokenProvider,
)

/**
 * The one place this SDK's identity becomes Stream's Android core's: [credentials]' user and key,
 * and the tokens [token] gives, asked again each time core needs one.
 */
private fun coreIdentity(
    credentials: StreamCredentials,
    token: suspend () -> String,
): CoreIdentity =
    CoreIdentity(
        user =
            StreamUser(
                id = StreamUserId.fromString(credentials.user.id),
                name = credentials.user.name.ifEmpty { null },
                imageURL = credentials.user.image.ifEmpty { null },
            ),
        apiKey = StreamApiKey.fromString(credentials.apiKey),
        tokens = StreamTokenProvider { StreamToken.fromString(token()) },
    )

/** Core's client as the socket a [ChatConnection] reads. */
private class CoreSocket(private val client: StreamClient, scope: CoroutineScope) : ChatSocket {
    override val connectionId: StateFlow<String?> =
        client.connectionState
            .map { (it as? StreamConnectionState.Connected)?.connectionId }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                (client.connectionState.value as? StreamConnectionState.Connected)?.connectionId,
            )

    override val isDown: StateFlow<Boolean> =
        client.connectionState
            .map { it is StreamConnectionState.Disconnected }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                client.connectionState.value is StreamConnectionState.Disconnected,
            )

    override suspend fun connect() {
        client.connect().onFailure { error ->
            if (error is CancellationException) throw error
            val said = (error as? StreamEndpointException)?.apiError
            val status = said?.statusCode ?: throw error
            val refusal = ChatRefusal(status, said.code, said.message ?: "status $status")
            throw AgentsException.ChatFailed(
                "Stream Chat refused the socket (${refusal.message})",
                refusal,
            )
        }
    }

    override fun listen(onFrame: (String) -> Unit): AutoCloseable {
        val listener =
            object : StreamClientListener {
                override fun onEvent(event: Any) {
                    when (event) {
                        is String -> onFrame(event)
                        is StreamAggregatedEvent<*> ->
                            for (each in event.events) if (each is String) onFrame(each)
                    }
                }
            }
        val subscription =
            client
                .subscribe(
                    listener,
                    StreamSubscriptionManager.Options(
                        StreamSubscriptionManager.Options.Retention.KEEP_UNTIL_CANCELLED
                    ),
                )
                .getOrThrow()
        return AutoCloseable { subscription.cancel() }
    }

    override suspend fun close() {
        client.disconnect()
    }
}

/**
 * Whether the app is in the foreground, as [ProcessLifecycleOwner] says, with a default network
 * that reaches the internet, so a socket opened now can stay open.
 */
private fun foregroundWithNetwork(context: Context): Boolean {
    val started =
        ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    if (!started) return false
    val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return true
    val network = connectivity.activeNetwork ?: return false
    return connectivity
        .getNetworkCapabilities(network)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
}

/** Core's token manager, which the socket shares, as the tokens a [ChatConnection] sends. */
private class CoreTokens(private val manager: StreamTokenManager) : ChatTokens {
    override suspend fun token(): String =
        manager
            .loadIfAbsent()
            .getOrElse { error ->
                if (error is CancellationException) throw error
                throw (error as? AgentsException
                    ?: AgentsException.ChatFailed("no token for Stream Chat could be had", error))
            }
            .rawValue

    override fun expire() {
        manager.invalidate()
    }
}

/** Stream Chat's events as the text they came in, which [ChatEvent.of] reads. */
private object Frames : StreamEventSerialization<String> {
    override fun serialize(data: String): Result<String> = Result.success(data)

    override fun deserialize(raw: String): Result<String> = Result.success(raw)
}

/**
 * What Stream's Android core logs, as this SDK's logcat lines: a warning or an error only, and
 * never what it failed with as a throwable, which would print its stack trace and the messages of
 * its causes. Below a warning core writes every frame the socket reads, and a frame holds what was
 * said, so nothing below one is even put into words.
 */
internal class CoreLog(private val write: (String) -> Unit = ::warn) : StreamLoggerProvider {
    override fun taggedLogger(tag: String): StreamLogger =
        object : StreamLogger {
            override fun log(
                level: StreamLogger.LogLevel,
                throwable: Throwable?,
                message: () -> String,
            ) {
                if (level.level < StreamLogger.LogLevel.Warning.level) return
                write(
                    "Stream Chat: " + message() + throwable?.let { " (${described(it)})" }.orEmpty()
                )
            }
        }
}

private const val CHAT_SOCKET = "wss://chat.stream-io-api.com/api/v2/connect"

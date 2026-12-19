package cn.duxinglan.rtc.client.call

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import cn.duxinglan.rtc.client.signaling.SignalSocket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.OkHttpClient
import org.webrtc.EglBase
import org.webrtc.PeerConnectionFactory
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** 管理一次通话的用户意图和重连周期。所有可变会话数据只在队列中访问。 */
internal class CallViewModel(application: Application) : AndroidViewModel(application) {
    private val queue = ScheduledThreadPoolExecutor(1).apply {
        removeOnCancelPolicy = true
        setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
    }
    private val http = OkHttpClient.Builder().pingInterval(15, TimeUnit.SECONDS).build()
    private val mutableState = MutableStateFlow(CallState())
    val state = mutableState.asStateFlow()

    init {
        PeerConnectionFactory.initialize(PeerConnectionFactory.InitializationOptions.builder(application)
            .createInitializationOptions())
    }

    private val egl = EglBase.create()
    val eglContext = egl.eglBaseContext
    private var session: CallSession? = null
    private var reconnect: ScheduledFuture<*>? = null
    private var retries = 0

    fun validationError(address: String) = SignalSocket.validationError(address.trim())

    fun join(address: String) = queue.execute {
        if (session == null && reconnect == null) {
            retries = 0
            start(address.trim(), Publication())
        }
    }

    private fun start(address: String, publication: Publication) {
        reconnect = null
        val current = CallSession(
            getApplication(), eglContext, queue, publication,
            onState = { mutableState.value = it },
            onConnected = { retries = 0 },
            onFailure = { reason, desired -> retry(address, desired, reason) }
        )
        session = current
        current.runSafely { connect(http, address) }
    }

    private fun retry(address: String, publication: Publication, reason: String) {
        session?.close()
        session = null
        if (++retries > MAX_RETRIES) {
            mutableState.value = CallState(CallPhase.Failed(reason))
            return
        }
        mutableState.value = CallState(CallPhase.Reconnecting(reason, retries, MAX_RETRIES))
        reconnect = queue.schedule({ start(address, publication) }, retries.toLong(), TimeUnit.SECONDS)
    }

    private fun update(action: CallSession.() -> Unit) = queue.execute { session?.runSafely(action) }

    fun toggleMic() = update(CallSession::toggleMic)
    fun toggleCamera() = update(CallSession::toggleCamera)
    fun mute() = update(CallSession::mute)
    fun switchCamera() = update(CallSession::switchCamera)

    fun leave() = queue.execute {
        reconnect?.cancel(false)
        reconnect = null
        session?.close()
        session = null
        mutableState.value = CallState()
    }

    override fun onCleared() {
        leave()
        queue.execute {
            http.connectionPool.evictAll()
            egl.release()
            queue.shutdown()
        }
    }

    private companion object {
        const val MAX_RETRIES = 3
    }
}

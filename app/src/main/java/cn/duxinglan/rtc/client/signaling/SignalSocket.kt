package cn.duxinglan.rtc.client.signaling

import android.security.NetworkSecurityPolicy
import okhttp3.*
import org.webrtc.SessionDescription

/** 封装连接及端点身份，所有协议处理均回到会话队列。 */
internal class SignalSocket(
    private val dispatch: (() -> Unit) -> Unit,
    private val onOpen: () -> Unit,
    private val onSignal: (Signal) -> Unit,
    private val onFailure: (String) -> Unit
) : WebSocketListener() {
    private var socket: WebSocket? = null
    private var endpoint: String? = null

    fun connect(http: OkHttpClient, address: String) {
        socket = http.newWebSocket(Request.Builder().url(address).build(), this)
    }

    override fun onOpen(webSocket: WebSocket, response: Response) = dispatch {
        check(webSocket.send(SignalCodec.init()))
        onOpen()
    }

    override fun onMessage(webSocket: WebSocket, text: String) = dispatch {
        SignalCodec.decode(text, endpoint)?.let { signal ->
            if (signal is Signal.Initialized) endpoint = signal.id
            onSignal(signal)
        }
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
        dispatch { onFailure("信令连接失败") }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) =
        dispatch { onFailure("服务端断开") }

    fun send(description: SessionDescription) {
        check(checkNotNull(socket).send(SignalCodec.encode(checkNotNull(endpoint), description)))
    }

    fun close() {
        socket?.cancel()
        socket = null
        endpoint = null
    }

    companion object {
        fun validationError(address: String): String? {
            val invalid = "请输入有效的 ws:// 或 wss:// 地址"
            if (!address.startsWith("ws://") && !address.startsWith("wss://")) return invalid
            val url = try {
                Request.Builder().url(address).build().url
            } catch (_: IllegalArgumentException) {
                return invalid
            }
            if (!url.isHttps && !NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(url.host)) {
                return "该主机需要使用 wss://"
            }
            return null
        }
    }
}

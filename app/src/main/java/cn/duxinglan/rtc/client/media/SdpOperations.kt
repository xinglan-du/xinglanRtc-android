package cn.duxinglan.rtc.client.media

import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** 仅在独立协商线程等待，SDK 回调直接完成本次操作。 */
internal fun awaitSdp(start: (SdpObserver) -> Unit): SessionDescription? {
    val result = CompletableFuture<SessionDescription?>()
    start(object : SdpObserver {
        override fun onCreateSuccess(description: SessionDescription) { result.complete(description) }
        override fun onSetSuccess() { result.complete(null) }
        override fun onCreateFailure(reason: String) { result.completeExceptionally(IllegalStateException("创建 SDP 失败")) }
        override fun onSetFailure(reason: String) { result.completeExceptionally(IllegalStateException("应用 SDP 失败")) }
    })
    return result.get(10, TimeUnit.SECONDS)
}

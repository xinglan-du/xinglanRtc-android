package cn.duxinglan.rtc.client.call

import android.content.Context
import android.util.Log
import cn.duxinglan.rtc.client.media.*
import cn.duxinglan.rtc.client.signaling.Signal
import cn.duxinglan.rtc.client.signaling.SignalSocket
import okhttp3.OkHttpClient
import org.webrtc.*
import org.webrtc.PeerConnection.*
import org.webrtc.SessionDescription.Type
import java.util.concurrent.*

/** 一次连接对应一个会话，负责串行协商、媒体变更和超时。 */
internal class CallSession(
    context: Context,
    private val eglContext: EglBase.Context,
    private val queue: ScheduledThreadPoolExecutor,
    publication: Publication,
    private val onState: (CallState) -> Unit,
    private val onConnected: () -> Unit,
    private val onFailure: (String, Publication) -> Unit
) : PeerConnection.Observer {
    private var mic = publication.mic
    private var camera = publication.camera
    private var muted = publication.muted
    private var state = CallState(phase = CallPhase.Connecting, mic = mic, camera = camera, muted = muted)
        set(value) {
            field = value
            onState(value)
        }
    private val media = Capture(context, eglContext)
    private lateinit var tracks: MediaTracks
    private val socket = SignalSocket(
        dispatch = { action -> post { action() } },
        onOpen = { state = state.copy(phase = CallPhase.Initializing) },
        onSignal = ::receive,
        onFailure = ::fail
    )
    private var factory: PeerConnectionFactory? = null
    private var peer: PeerConnection? = null
    private val pc get() = checkNotNull(peer)
    private lateinit var id: String
    private var closed = false
    private var ready = false
    private var pending = false
    private var retryOffer = false
    private var deadline: ScheduledFuture<*>? = null
    private var connectivity: ScheduledFuture<*>? = null
    private var statistics: ScheduledFuture<*>? = null

    fun runSafely(action: CallSession.() -> Unit) {
        if (closed) return
        try {
            action()
        } catch (failure: Exception) {
            Log.w("Xinglan", "会话失败 ${failure.javaClass.simpleName}")
            fail("协商或采集失败")
        }
    }

    private fun post(action: CallSession.() -> Unit) {
        try {
            queue.execute { runSafely(action) }
        } catch (_: RejectedExecutionException) {
            // ViewModel 已释放，忽略迟到的 SDK 回调
        }
    }

    fun connect(http: OkHttpClient, address: String) {
        onState(state)
        socket.connect(http, address)
        timeout("初始化超时")
    }

    private fun timeout(reason: String) {
        deadline?.cancel(false)
        deadline = queue.schedule({ fail(reason) }, 30, TimeUnit.SECONDS)
    }

    private fun fail(reason: String) {
        if (!closed) onFailure(reason, Publication(mic, camera, muted))
    }

    fun close() {
        if (closed) return
        closed = true
        deadline?.cancel(false)
        connectivity?.cancel(false)
        statistics?.cancel(false)
        socket.close()
        peer?.dispose()
        peer = null
        media.closeCamera()
        media.closeMic()
        factory?.dispose()
        factory = null
    }

    private fun receive(signal: Signal) {
        when (signal) {
            is Signal.Initialized -> {
                id = signal.id
                val engine = PeerConnectionFactory.builder()
                    .setVideoEncoderFactory(DefaultVideoEncoderFactory(eglContext, true, true))
                    .setVideoDecoderFactory(DefaultVideoDecoderFactory(eglContext))
                    .createPeerConnectionFactory()
                factory = engine
                val config = RTCConfiguration(emptyList()).apply { sdpSemantics = SdpSemantics.UNIFIED_PLAN }
                peer = checkNotNull(engine.createPeerConnection(config, this))
                tracks = MediaTracks(pc)
                state = state.copy(phase = CallPhase.AwaitingOffer)
            }
            is Signal.Description -> negotiate(signal.sdp)
        }
    }

    private fun local(type: Type) {
        val description = checkNotNull(awaitSdp {
            if (type == Type.OFFER) pc.createOffer(it, MediaConstraints())
            else pc.createAnswer(it, MediaConstraints())
        })
        awaitSdp { pc.setLocalDescription(it, description) }
        socket.send(pc.localDescription)
    }

    private fun negotiate(remote: SessionDescription) {
        if (remote.type == Type.OFFER) {
            if (pending) {
                // 让服务端优先完成订阅变更，本地发布意图在稳定后重新提交
                deadline?.cancel(false)
                awaitSdp { pc.setLocalDescription(it, SessionDescription(Type.ROLLBACK, "")) }
                pending = false
                retryOffer = true
            }
            awaitSdp { pc.setRemoteDescription(it, remote) }
            local(Type.ANSWER)
        } else {
            if (!pending || pc.signalingState() != SignalingState.HAVE_LOCAL_OFFER) {
                Log.w("Xinglan", "忽略非预期 Answer")
                return
            }
            awaitSdp { pc.setRemoteDescription(it, remote) }
            pending = false
        }
        deadline?.cancel(false)
        if (!ready) {
            ready = true
            watchConnection()
            statistics = queue.scheduleWithFixedDelay({
                runSafely { collectStats() }
            }, 2, 3, TimeUnit.SECONDS)
        }
        state = state.copy(remote = tracks.syncTracks(remote.description, state.remote))
        publish()
    }

    fun toggleMic() {
        mic = !mic
        muted = false
        media.audio?.setEnabled(mic)
        publish()
    }

    fun toggleCamera() {
        camera = !camera
        media.video?.setEnabled(camera)
        publish()
    }

    fun mute() {
        if (mic) {
            muted = !muted
            media.audio?.setEnabled(!muted)
            refresh()
        }
    }

    fun switchCamera() {
        media.switch { current, name ->
            post {
                media.switched(current, name)
                state = state.copy(notice = if (name == null) "无法切换相机" else "")
                refresh()
            }
        }
    }

    private fun publish() {
        refresh()
        if (!ready || pending || pc.signalingState() != SignalingState.STABLE) return
        val changeAudio = mic != (media.audio != null)
        val changeVideo = camera != (media.video != null)
        if (!changeAudio && !changeVideo && !retryOffer) return
        val engine = checkNotNull(factory)
        if (changeAudio || retryOffer) {
            if (mic && media.audio == null) media.openMic(engine)
            media.audio?.setEnabled(!muted && mic)
            tracks.bindAudio(media.audio.takeIf { mic })
            if (!mic) media.closeMic()
        }
        if (changeVideo || retryOffer) {
            if (camera && media.video == null) {
                media.openCamera(engine) { failedFeed ->
                    post {
                        if (media.preview === failedFeed && camera) {
                            camera = false
                            state = state.copy(notice = "相机不可用")
                            publish()
                        }
                    }
                }
            }
            tracks.bindVideo(media.video.takeIf { camera })
            if (!camera) media.closeCamera()
        }
        retryOffer = false
        local(Type.OFFER)
        pending = true
        timeout("等待 Answer 超时")
        refresh()
    }

    private fun refresh() {
        if (!ready) return
        state = state.copy(
            phase = CallPhase.Joined(id, pending, tracks.hasRejectedSender()),
            mic = mic, camera = camera, muted = muted,
            preview = media.preview.takeIf { camera }, mirror = media.front
        )
    }

    private fun collectStats() {
        pc.getStats { report ->
            val entries = report.statsMap.values
            fun sum(type: String, key: String) = entries.filter { it.type == type }
                .sumOf { (it.members[key] as? Number)?.toLong() ?: 0L }
            val up = sum("outbound-rtp", "bytesSent")
            val down = sum("inbound-rtp", "bytesReceived")
            val frames = sum("inbound-rtp", "framesDecoded")
            val samples = sum("inbound-rtp", "totalSamplesReceived")
            post {
                if (!pending && pc.connectionState() == PeerConnectionState.CONNECTED) onConnected()
                state = state.copy(stats = MediaStats(up, down, frames, samples))
            }
        }
    }

    private fun watchConnection() {
        connectivity?.cancel(false)
        if (pc.connectionState() != PeerConnectionState.CONNECTED) {
            connectivity = queue.schedule({ fail("媒体连接超时") }, 30, TimeUnit.SECONDS)
        }
    }

    override fun onConnectionChange(value: PeerConnectionState) = post {
        when (value) {
            PeerConnectionState.CONNECTED -> {
                connectivity?.cancel(false)
            }
            PeerConnectionState.DISCONNECTED -> watchConnection()
            PeerConnectionState.FAILED -> fail("媒体连接失败")
            else -> Unit
        }
    }

    override fun onIceConnectionChange(value: IceConnectionState) = post { state = state.copy(ice = "ICE $value") }
    override fun onSignalingChange(value: SignalingState) = Unit
    override fun onIceConnectionReceivingChange(value: Boolean) = Unit
    override fun onIceGatheringChange(value: IceGatheringState) = Unit
    override fun onIceCandidate(candidate: IceCandidate) = Unit
    override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>) = Unit
    override fun onAddStream(stream: MediaStream) = Unit
    override fun onRemoveStream(stream: MediaStream) = Unit
    override fun onDataChannel(channel: DataChannel) = Unit
    override fun onRenegotiationNeeded() = Unit
}

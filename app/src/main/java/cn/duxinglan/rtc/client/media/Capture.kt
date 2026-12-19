package cn.duxinglan.rtc.client.media

import android.content.Context
import org.webrtc.*

/** 渲染器跟随界面生命周期，轨道跟随协商生命周期。 */
internal class Feed : VideoSink {
    private var target: VideoSink? = null
    @Synchronized fun bind(sink: VideoSink?) { target = sink }
    @Synchronized override fun onFrame(frame: VideoFrame) { target?.onFrame(frame) }
}

internal class Capture(private val context: Context, private val egl: EglBase.Context) {
    private var texture: SurfaceTextureHelper? = null
    private var camera: CameraVideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var audioSource: AudioSource? = null
    var video: VideoTrack? = null
        private set
    var audio: AudioTrack? = null
        private set
    var preview: Feed? = null
        private set
    var front = true
    private var device: String? = null

    fun openCamera(factory: PeerConnectionFactory, failure: (Feed) -> Unit) {
        val feed = Feed()
        val cameras = Camera2Enumerator(context)
        val name = device ?: cameras.deviceNames.firstOrNull { cameras.isFrontFacing(it) }
            ?: cameras.deviceNames.firstOrNull() ?: error("未找到相机")
        front = cameras.isFrontFacing(name)
        val capturer = checkNotNull(cameras.createCapturer(name, object : CameraVideoCapturer.CameraEventsHandler {
            override fun onCameraError(message: String) = failure(feed)
            override fun onCameraDisconnected() = failure(feed)
            override fun onCameraFreezed(message: String) = failure(feed)
            override fun onCameraOpening(name: String) = Unit
            override fun onFirstFrameAvailable() = Unit
            override fun onCameraClosed() = Unit
        }))
        camera = capturer
        val source = factory.createVideoSource(false)
        videoSource = source
        texture = checkNotNull(SurfaceTextureHelper.create("XinglanCamera", egl))
        capturer.initialize(texture, context, source.capturerObserver)
        video = factory.createVideoTrack("camera", source)
        preview = feed.also { video!!.addSink(it) }
        capturer.startCapture(1280, 720, 30)
    }

    fun switch(done: (CameraVideoCapturer, String?) -> Unit) {
        val current = camera ?: return
        val cameras = Camera2Enumerator(context)
        val next = cameras.deviceNames.firstOrNull { cameras.isFrontFacing(it) != front }
            ?: return done(current, null)
        current.switchCamera(object : CameraVideoCapturer.CameraSwitchHandler {
            override fun onCameraSwitchDone(frontFacing: Boolean) = done(current, next)
            override fun onCameraSwitchError(message: String) = done(current, null)
        }, next)
    }

    fun switched(current: CameraVideoCapturer, name: String?) {
        if (camera === current && name != null) {
            device = name
            front = Camera2Enumerator(context).isFrontFacing(name)
        }
    }

    fun openMic(factory: PeerConnectionFactory) {
        audioSource = factory.createAudioSource(MediaConstraints())
        audio = factory.createAudioTrack("microphone", audioSource)
    }

    fun closeMic() {
        audio?.dispose()
        audio = null
        audioSource?.dispose()
        audioSource = null
    }

    fun closeCamera() {
        camera?.stopCapture()
        camera?.dispose()
        camera = null
        video?.dispose()
        video = null
        preview = null
        videoSource?.dispose()
        videoSource = null
        texture?.dispose()
        texture = null
    }
}

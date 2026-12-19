package cn.duxinglan.rtc.client.media

import org.webrtc.*
import org.webrtc.RtpTransceiver.RtpTransceiverDirection.*

/** 同一 PeerConnection 的收发轨道必须使用同一份 transceiver 列表。 */
internal class MediaTracks(private val pc: PeerConnection) {
    private var tracks = mutableListOf<RtpTransceiver>()
    private var audioSender: String? = null
    private var videoSender: String? = null

    fun bindAudio(track: AudioTrack?) {
        audioSender = bind(audioSender, track)
    }

    fun bindVideo(track: VideoTrack?) {
        videoSender = bind(videoSender, track)
    }

    fun hasRejectedSender(): Boolean = tracks.any {
        (it.sender.id() == audioSender || it.sender.id() == videoSender) && it.direction == SEND_ONLY &&
            it.currentDirection !in listOf(SEND_ONLY, SEND_RECV)
    }

    fun syncTracks(sdp: String, previous: Map<String, Feed>): Map<String, Feed> {
        // 获取新列表会释放旧 Java 包装对象及其视频 sink，按 MID 重新挂接
        tracks = pc.transceivers.toMutableList()
        val active = sdp.split(Regex("(?m)^m=")).drop(1).mapNotNull { section ->
            val lines = section.lineSequence()
            if (lines.any { it.startsWith("a=msid:") || it.startsWith("a=ssrc:") }) {
                lines.firstOrNull { it.startsWith("a=mid:") }?.substringAfter(':')
            } else null
        }.toSet()
        val videos = linkedMapOf<String, Feed>()
        for (transceiver in tracks) {
            val mid = transceiver.mid ?: continue
            if (transceiver.currentDirection !in listOf(RECV_ONLY, SEND_RECV)) continue
            val track = transceiver.receiver.track() ?: continue
            val live = mid in active && track.state() == MediaStreamTrack.State.LIVE
            track.setEnabled(live)
            if (live && track is VideoTrack) {
                val feed = previous[mid] ?: Feed()
                track.addSink(feed)
                videos[mid] = feed
            }
        }
        return videos
    }

    private fun bind(senderId: String?, track: MediaStreamTrack?): String? {
        val existing = tracks.firstOrNull { it.sender.id() == senderId && !it.isStopped }
        if (existing == null) {
            if (track == null) return null
            val added = pc.addTransceiver(track, RtpTransceiver.RtpTransceiverInit(SEND_ONLY))
            tracks.add(added)
            return added.sender.id()
        }
        check(existing.sender.setTrack(track, false))
        check(existing.setDirection(if (track == null) INACTIVE else SEND_ONLY))
        return senderId
    }
}

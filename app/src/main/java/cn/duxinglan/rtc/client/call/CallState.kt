package cn.duxinglan.rtc.client.call

import cn.duxinglan.rtc.client.media.Feed

/** 可发布表示首轮 SDP 已完成，ICE 连通性单独展示。 */
internal sealed interface CallPhase {
    data object Idle : CallPhase
    data object Connecting : CallPhase
    data object Initializing : CallPhase
    data object AwaitingOffer : CallPhase
    data class Joined(val endpoint: String, val publishing: Boolean, val rejected: Boolean) : CallPhase
    data class Reconnecting(val reason: String, val attempt: Int, val limit: Int) : CallPhase
    data class Failed(val reason: String) : CallPhase
}

/** 仅保存可观察快照，界面不持有原生轨道。 */
internal data class CallState(
    val phase: CallPhase = CallPhase.Idle, val ice: String = "",
    val mic: Boolean = false, val camera: Boolean = false, val muted: Boolean = false,
    val preview: Feed? = null, val mirror: Boolean = false,
    val remote: Map<String, Feed> = emptyMap(), val stats: MediaStats? = null, val notice: String = ""
) {
    val active get() = phase != CallPhase.Idle && phase !is CallPhase.Failed
    val ready get() = phase is CallPhase.Joined
}

internal data class MediaStats(val sent: Long, val received: Long, val frames: Long, val samples: Long)

/** 用户希望发布的媒体，跨连接保留，主动退出时重置。 */
internal data class Publication(val mic: Boolean = false, val camera: Boolean = false, val muted: Boolean = false)

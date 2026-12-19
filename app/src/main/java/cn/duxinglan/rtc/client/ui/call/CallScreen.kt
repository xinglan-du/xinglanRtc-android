package cn.duxinglan.rtc.client.ui.call

import android.Manifest.permission.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import cn.duxinglan.rtc.client.call.CallPhase
import cn.duxinglan.rtc.client.call.CallViewModel
import cn.duxinglan.rtc.client.media.Feed
import org.webrtc.EglBase
import org.webrtc.RendererCommon
import org.webrtc.SurfaceViewRenderer

@Composable
internal fun CallScreen(viewModel: CallViewModel) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsState()
    var address by rememberSaveable { mutableStateOf("ws://10.240.1.121:8080/xinglan") }
    var error by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it) pending?.invoke() else error = "权限未授予，请允许后重试"
        pending = null
    }
    fun permit(permission: String, action: () -> Unit) {
        error = ""
        if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) {
            action()
        } else {
            pending = action
            permissions.launch(permission)
        }
    }

    Scaffold(modifier = Modifier.imePadding(), bottomBar = {
        if (state.active) {
            Surface {
                Column(Modifier.navigationBarsPadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (state.ready) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(modifier = Modifier.weight(1f), onClick = {
                                if (state.mic) viewModel.toggleMic() else permit(RECORD_AUDIO, viewModel::toggleMic)
                            }) { Text(if (state.mic) "关闭麦克风" else "开启麦克风") }
                            FilledTonalButton(modifier = Modifier.weight(1f), onClick = {
                                if (state.camera) viewModel.toggleCamera() else permit(CAMERA, viewModel::toggleCamera)
                            }) { Text(if (state.camera) "关闭相机" else "开启相机") }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (state.ready && state.mic) TextButton(onClick = viewModel::mute) {
                            Text(if (state.muted) "解除静音" else "静音")
                        }
                        if (state.ready && state.camera) TextButton(onClick = viewModel::switchCamera) { Text("翻转相机") }
                        Spacer(Modifier.weight(1f))
                        Button(onClick = viewModel::leave, colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )) { Text("退出通话") }
                    }
                }
            }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("星澜 RTC", style = MaterialTheme.typography.headlineMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(9.dp).background(if (state.ready) MaterialTheme.colorScheme.primary
                    else Color.Gray, CircleShape))
                Text(state.phase.label(), Modifier.weight(1f))
                Text(state.ice, style = MaterialTheme.typography.labelMedium)
            }
            if (error.isNotEmpty() || state.notice.isNotEmpty()) {
                Text(error.ifEmpty { state.notice }, color = MaterialTheme.colorScheme.error)
            }
            if (!state.active) {
                Spacer(Modifier.height(24.dp))
                Text("加入默认房间", style = MaterialTheme.typography.titleLarge)
                Text("加入后自动接收房间内的音视频。麦克风和相机默认关闭，切到后台将退出通话。")
                OutlinedTextField(value = address, onValueChange = { address = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(), label = { Text("WebSocket 地址") })
                Text("仅允许 10.240.1.121 使用明文 ws，其他主机请使用 wss", style = MaterialTheme.typography.bodySmall)
                Button(modifier = Modifier.fillMaxWidth().height(52.dp), onClick = {
                    error = ""
                    val validationError = viewModel.validationError(address)
                    if (validationError != null) {
                        error = validationError
                    } else if (Build.VERSION.SDK_INT >= 37) {
                        permit(ACCESS_LOCAL_NETWORK) { viewModel.join(address) }
                    } else {
                        viewModel.join(address)
                    }
                }) { Text("加入通话") }
            } else {
                state.stats?.let {
                    Text("↑ ${it.sent} B   ↓ ${it.received} B\n解码 ${it.frames} 帧   音频 ${it.samples} 采样",
                        style = MaterialTheme.typography.bodySmall)
                }
                if (!state.ready) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.ready && state.remote.isEmpty()) Text("等待远端视频")
                state.remote.forEach { (mid, feed) ->
                    key(feed) { Video("远端视频 · MID $mid", feed, viewModel.eglContext, false) }
                }
                state.preview?.let { feed ->
                    key(feed) { Video("本地预览", feed, viewModel.eglContext, state.mirror) }
                }
            }
        }
    }
}

@Composable
private fun Video(label: String, feed: Feed, egl: EglBase.Context, mirror: Boolean) {
    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    AndroidView(modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f), factory = { context ->
        SurfaceViewRenderer(context).apply {
            init(egl, null)
            setScalingType(RendererCommon.ScalingType.SCALE_ASPECT_FIT)
            feed.bind(this)
        }
    }, update = { it.setMirror(mirror) }, onRelease = {
        feed.bind(null)
        it.release()
    })
}

private fun CallPhase.label(): String = when (this) {
    CallPhase.Idle -> "尚未连接"
    CallPhase.Connecting -> "正在连接"
    CallPhase.Initializing -> "申请端点"
    CallPhase.AwaitingOffer -> "等待首份 Offer"
    is CallPhase.Joined -> when {
        publishing -> "发布协商中"
        rejected -> "部分发布未被接受"
        else -> "端点 $endpoint"
    }
    is CallPhase.Reconnecting -> "$reason，重连 $attempt/$limit"
    is CallPhase.Failed -> reason
}

package cn.duxinglan.rtc.client

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import cn.duxinglan.rtc.client.call.CallViewModel
import cn.duxinglan.rtc.client.ui.call.CallScreen

class MainActivity : ComponentActivity() {
    private val viewModel by viewModels<CallViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(darkColorScheme(primary = Color(0xFF77E2CB), background = Color(0xFF0D141E),
                surface = Color(0xFF182433), onPrimary = Color(0xFF00382F))) {
                CallScreen(viewModel)
            }
        }
    }

    override fun onStop() {
        super.onStop()
        viewModel.leave()
    }
}

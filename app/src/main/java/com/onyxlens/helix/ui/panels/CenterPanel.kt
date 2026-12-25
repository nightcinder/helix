package com.onyxlens.helix.ui.panels

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.onyxlens.helix.ui.state.DashboardViewModel
import com.onyxlens.helix.ui.state.MonitoringViewModel
import com.onyxlens.helix.ui.state.StreamViewModel
import com.onyxlens.helix.ui.stream.StreamScreen
import com.onyxlens.helix.ui.stream.rememberLaunchHosts

@Composable
fun CenterPanel(
    streamViewModel: StreamViewModel,
    dashboardViewModel: DashboardViewModel,
    monitoringViewModel: MonitoringViewModel?,
    modifier: Modifier = Modifier,
    phone: Boolean = false,
) {
    // StreamScreen is the only child, so it and its SurfaceView stay mounted across connects. The PCs are only read
    // while the launch screen shows them. The streaming controls live in the header / dock, so nothing is drawn over
    // the video.
    StreamScreen(
        viewModel = streamViewModel,
        modifier = modifier.fillMaxSize(),
        controlsInHeader = true,
        phone = phone,
        launchHosts = {
            rememberLaunchHosts(streamViewModel, dashboardViewModel, monitoringViewModel, pickHere = true)
        },
    )
}

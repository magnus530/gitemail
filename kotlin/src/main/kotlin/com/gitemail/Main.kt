package com.gitemail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DarkColors = darkColorScheme(
    background = Color(0xFF0D1117),
    surface = Color(0xFF161B22),
    surfaceVariant = Color(0xFF21262D),
    primary = Color(0xFF58A6FF),
    onPrimary = Color.White,
    onBackground = Color(0xFFC9D1D9),
    onSurface = Color(0xFFC9D1D9),
    onSurfaceVariant = Color(0xFF8B949E),
    outline = Color(0xFF30363D),
    outlineVariant = Color(0xFF484F58),
    error = Color(0xFFF85149),
    onError = Color.White,
)

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "gitemail — GitHub social graph",
        state = rememberWindowState(width = 1280.dp, height = 820.dp),
    ) {
        MaterialTheme(colorScheme = DarkColors) {
            App()
        }
    }
}

@Composable
private fun App() {
    var params by remember { mutableStateOf(ScanParams(username = "")) }
    var result by remember { mutableStateOf<GraphResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selectedLogin by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    Row(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        SettingsPanel(
            params = params,
            onParamsChange = { params = it },
            loading = loading,
            error = error,
            stats = result?.let {
                "${it.nodes.size} users · ${it.edges.size} edges · " +
                        "${it.nodes.sumOf { n -> n.emails.size }} emails"
            },
            onScan = {
                if (params.username.isBlank()) {
                    error = "username is required"
                    return@SettingsPanel
                }
                scope.launch {
                    loading = true
                    error = null
                    try {
                        val r = withContext(Dispatchers.IO) { runScan(params) }
                        result = r
                        selectedLogin = null
                    } catch (e: ScanError) {
                        error = e.message
                    } catch (e: Exception) {
                        error = "${e::class.simpleName}: ${e.message}"
                    } finally {
                        loading = false
                    }
                }
            },
            modifier = Modifier.width(340.dp).fillMaxHeight(),
        )
        VerticalDivider()
        GraphView(
            graph = result,
            selectedLogin = selectedLogin,
            onSelect = { selectedLogin = it },
            modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        VerticalDivider()
        DetailsPanel(
            graph = result,
            selectedLogin = selectedLogin,
            modifier = Modifier.width(360.dp).fillMaxHeight(),
        )
    }
}

@Composable
private fun VerticalDivider() {
    Box(
        modifier = Modifier
            .fillMaxHeight()
            .width(1.dp)
            .background(MaterialTheme.colorScheme.outline),
    )
}

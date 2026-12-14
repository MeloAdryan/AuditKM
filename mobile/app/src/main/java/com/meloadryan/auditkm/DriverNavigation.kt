package com.meloadryan.auditkm

import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal enum class DriverTab(val label: String) {
    HOME("Início"), TRIP("Viagem"), HISTORY("Histórico"), ACCOUNT("Conta")
}

internal val DriverNavy = Color(0xFF172B43)
internal val DriverBackground = Color(0xFFF4F5F7)
internal val DriverMuted = Color(0xFF526170)
internal val DriverTeal = Color(0xFF285E54)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
internal fun DriverScaffold(tab: DriverTab, showNavigation: Boolean, hasActiveTrip: Boolean,
    busy: Boolean, onNavigate: (DriverTab) -> Unit, flowTitle: String? = null, onFlowBack: () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit) {
    val activity = LocalContext.current as? ComponentActivity
    DisposableEffect(activity) {
        activity?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(0xFFF4F5F7.toInt(), 0xFF172B43.toInt()),
            navigationBarStyle = SystemBarStyle.light(0xFFFFFFFF.toInt(), 0xFF172B43.toInt()))
        onDispose {
            activity?.enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0xFF102C4C.toInt()),
                navigationBarStyle = SystemBarStyle.light(0xFFF1F4F8.toInt(), 0xFF102C4C.toInt()))
        }
    }
    MaterialTheme(colorScheme = lightColorScheme(
        primary = DriverNavy, onPrimary = Color.White,
        primaryContainer = Color(0xFFE0E7EE), onPrimaryContainer = DriverNavy,
        secondary = DriverTeal, onSecondary = Color.White,
        secondaryContainer = Color(0xFFDCEFE9), onSecondaryContainer = DriverTeal,
        tertiary = DriverTeal, onTertiary = Color.White,
        tertiaryContainer = Color(0xFFE7F0EC), onTertiaryContainer = DriverTeal,
        background = DriverBackground, onBackground = DriverNavy,
        surface = Color.White, onSurface = DriverNavy,
        surfaceVariant = Color(0xFFECEFF2), onSurfaceVariant = DriverMuted,
        surfaceTint = Color.White, outline = Color(0xFF7A8793), outlineVariant = Color(0xFFDDE3E8),
        inverseSurface = DriverNavy, inverseOnSurface = Color.White, inversePrimary = Color(0xFFB8D9CD),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F8FA),
        surfaceContainer = DriverBackground, surfaceContainerHigh = Color(0xFFEDF0F3),
        surfaceContainerHighest = Color(0xFFE5E9ED)),
        shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(16.dp),
            large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(22.dp))) {
        Scaffold(containerColor = DriverBackground, contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                if (flowTitle != null) TopAppBar(title = { Text(flowTitle) },
                    navigationIcon = { TextButton(enabled = !busy, onClick = onFlowBack) { Text("‹ Voltar") } },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = DriverBackground, titleContentColor = DriverNavy))
            },
            bottomBar = {
                if (showNavigation) Column {
                    HorizontalDivider(color = Color(0xFFE1E5E9))
                    NavigationBar(containerColor = Color.White, tonalElevation = 0.dp) {
                        DriverTab.entries.forEach { destination ->
                            val selected = tab == destination
                            NavigationBarItem(selected = selected, enabled = !busy,
                                onClick = { onNavigate(destination) },
                                label = { Text(destination.label, maxLines = 1) },
                                icon = {
                                    if (destination == DriverTab.TRIP && hasActiveTrip) {
                                        BadgedBox(badge = { Badge(containerColor = DriverTeal) }) {
                                            DriverTabIcon(destination, if (selected) DriverTeal else DriverMuted)
                                        }
                                    } else DriverTabIcon(destination, if (selected) DriverTeal else DriverMuted)
                                },
                                colors = NavigationBarItemDefaults.colors(selectedIconColor = DriverTeal,
                                    selectedTextColor = DriverTeal, indicatorColor = Color(0xFFDCEFE9),
                                    unselectedIconColor = DriverMuted, unselectedTextColor = DriverMuted))
                        }
                    }
                }
            }, content = content)
    }
}

@Composable
internal fun DriverNavigationHeader(title: String, username: String) {
    Column(Modifier.fillMaxWidth().background(DriverNavy,
        RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)).padding(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("Olá, $username", color = Color(0xFFD2DBE3), fontSize = 14.sp)
        Text(title, color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun DriverTabIcon(tab: DriverTab, color: Color) {
    Canvas(Modifier.size(24.dp)) {
        fun p(x: Float, y: Float) = Offset(size.width * x / 24, size.height * y / 24)
        val width = size.width / 12
        val outline = Stroke(width = width, cap = StrokeCap.Round)
        when (tab) {
            DriverTab.HOME -> {
                val path = Path().apply {
                    moveTo(p(3f, 11f).x, p(3f, 11f).y)
                    lineTo(p(12f, 3f).x, p(12f, 3f).y)
                    lineTo(p(21f, 11f).x, p(21f, 11f).y)
                    moveTo(p(6f, 9f).x, p(6f, 9f).y)
                    lineTo(p(6f, 21f).x, p(6f, 21f).y)
                    lineTo(p(18f, 21f).x, p(18f, 21f).y)
                    lineTo(p(18f, 9f).x, p(18f, 9f).y)
                }
                drawPath(path, color, style = outline)
            }
            DriverTab.TRIP -> {
                drawCircle(color, size.width / 8, p(5f, 18f), style = outline)
                drawCircle(color, size.width / 8, p(19f, 6f), style = outline)
                val path = Path().apply {
                    moveTo(p(8f, 18f).x, p(8f, 18f).y)
                    cubicTo(p(22f, 19f).x, p(22f, 19f).y, p(0f, 4f).x, p(0f, 4f).y, p(16f, 6f).x, p(16f, 6f).y)
                }
                drawPath(path, color, style = outline)
            }
            DriverTab.HISTORY -> {
                drawCircle(color, size.width * .38f, p(12f, 12f), style = outline)
                drawLine(color, p(12f, 6f), p(12f, 12f), width, StrokeCap.Round)
                drawLine(color, p(12f, 12f), p(16f, 15f), width, StrokeCap.Round)
            }
            DriverTab.ACCOUNT -> {
                drawCircle(color, size.width / 6, p(12f, 7f), style = outline)
                val path = Path().apply {
                    moveTo(p(4f, 22f).x, p(4f, 22f).y)
                    cubicTo(p(4f, 11f).x, p(4f, 11f).y, p(20f, 11f).x, p(20f, 11f).y, p(20f, 22f).x, p(20f, 22f).y)
                }
                drawPath(path, color, style = outline)
            }
        }
    }
}

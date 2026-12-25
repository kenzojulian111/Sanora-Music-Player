package com.sonora.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.sonora.qobuz.QobuzAuthState

internal enum class ServiceConnectionStatus(val label: String) {
    Checking("Checking"),
    NotConnected("Not connected"),
    Connected("Connected"),
    Expired("Session expired"),
    Unavailable("Unavailable"),
}

internal fun qobuzConnectionStatus(state: QobuzAuthState?): ServiceConnectionStatus = when (state) {
    QobuzAuthState.ACTIVE -> ServiceConnectionStatus.Connected
    QobuzAuthState.EXPIRED -> ServiceConnectionStatus.Expired
    QobuzAuthState.SIGNED_OUT -> ServiceConnectionStatus.NotConnected
    null -> ServiceConnectionStatus.Checking
}

internal fun youtubeMusicConnectionStatus(activeId: String?, accountIds: Collection<String>): ServiceConnectionStatus =
    if (!activeId.isNullOrBlank() && activeId in accountIds) ServiceConnectionStatus.Connected
    else ServiceConnectionStatus.NotConnected

@Composable
internal fun ConnectedServiceCard(
    title: String,
    subtitle: String,
    detail: String,
    icon: Int,
    status: ServiceConnectionStatus,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    Column(
        Modifier.fillMaxWidth().clip(shape).background(Color(0xFF141416))
            .border(1.dp, Color.White.copy(alpha = .075f), shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val iconShape = RoundedCornerShape(12.dp)
            Box(
                Modifier.size(44.dp).clip(iconShape).background(Color.White.copy(alpha = .05f))
                    .border(1.dp, Color.White.copy(alpha = .08f), iconShape),
                contentAlignment = Alignment.Center,
            ) {
                Image(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(30.dp),
                    colorFilter = if (status == ServiceConnectionStatus.Connected) null
                        else ColorFilter.tint(Color.White.copy(alpha = .8f)),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .58f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(2.dp))
            ServiceStatusPill(status)
        }
        Text(detail, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = .55f),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        content()
    }
}

@Composable
private fun ServiceStatusPill(status: ServiceConnectionStatus) {
    val accent = when (status) {
        ServiceConnectionStatus.Connected -> Color(0xFF8FCBA3)
        ServiceConnectionStatus.Expired -> Color(0xFFE3C57E)
        ServiceConnectionStatus.Unavailable -> Color(0xFFE38B83)
        ServiceConnectionStatus.Checking, ServiceConnectionStatus.NotConnected -> Color.White.copy(alpha = .56f)
    }
    Row(
        Modifier.clip(CircleShape).background(accent.copy(alpha = .09f))
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(5.dp).background(accent, CircleShape))
        Text(status.label, color = accent, fontSize = 10.sp, lineHeight = 12.sp,
            maxLines = 1, overflow = TextOverflow.Clip)
    }
}

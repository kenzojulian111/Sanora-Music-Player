package com.sonora.ui.glass

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog

// Window-backed dialogs and popups cannot safely reuse the activity's RenderNode or its coordinates.
// Keep their native focus, back and IME handling and use the same frosted SURFACE material.
@Composable
internal fun GlassAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
) {
    Dialog(onDismissRequest) {
        SonoraLiquidGlassSurface(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp), LiquidGlassTier.SURFACE, backdrop = null) {
            CompositionLocalProvider(LocalContentColor provides Color.White) {
                Column(Modifier.fillMaxWidth().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall, title)
                    Box(Modifier.weight(1f, fill = false)) {
                        ProvideTextStyle(MaterialTheme.typography.bodyMedium, text)
                    }
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        dismissButton?.invoke()
                        confirmButton()
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GlassModalSheet(
    onDismissRequest: () -> Unit,
    showHandle: Boolean = true,
    skipPartial: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ModalBottomSheet(onDismissRequest, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartial),
        shape = sheetShape, containerColor = Color.Transparent, contentColor = Color.White,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
        scrimColor = Color.Black.copy(.45f), tonalElevation = 0.dp, dragHandle = null) {
        SonoraLiquidGlassSurface(Modifier.fillMaxWidth(), sheetShape, LiquidGlassTier.SURFACE, backdrop = null) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) {
                if (showHandle) BottomSheetDefaults.DragHandle(Modifier.align(Alignment.CenterHorizontally))
                content()
            }
        }
    }
}

@Composable
internal fun GlassDropdownMenu(
    expanded: Boolean, onDismissRequest: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(20.dp)
    DropdownMenu(expanded, onDismissRequest, shape = shape, containerColor = Color.Transparent,
        tonalElevation = 0.dp, shadowElevation = 0.dp) {
        SonoraLiquidGlassSurface(shape = shape, tier = LiquidGlassTier.SURFACE, backdrop = null) {
            Column(Modifier.padding(vertical = 6.dp), content = content)
        }
    }
}

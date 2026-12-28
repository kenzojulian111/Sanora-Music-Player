package com.sonora.ui.profile

import com.sonora.ui.theme.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.sonora.ui.Glyph
import com.sonora.ui.ProfileAvatar
import com.sonora.ui.Symbol
import com.sonora.ui.components.FloatingMenuState
import com.sonora.ui.glass.*
import com.sonora.ui.components.GlassStyle
import com.sonora.ui.components.floatingMenuOrigin
import com.sonora.ui.components.glassIsActive
import com.sonora.ui.components.glassTier

internal fun profileOrigin(avatar: Rect?, panel: Rect?) =
    floatingMenuOrigin(avatar, panel, TransformOrigin(.9f, .08f))

internal typealias ProfileMenuState = FloatingMenuState

internal val ProfileSecondaryText = Color.White.copy(.84f)

internal fun profileGlassStyle(api: Int, reducedEffects: Boolean = false) =
    GlassStyle(glassTier(api, reducedEffects), panel = true)

@Composable
internal fun ProfileTrigger(uri: String?, size: Dp, show: (Rect?) -> Unit, modifier: Modifier = Modifier) {
    var bounds by remember { mutableStateOf<Rect?>(null) }
    val press = remember { MutableInteractionSource() }
    IconButton({ show(bounds) }, modifier.sonoraPressScale(press).semantics { contentDescription = "Account menu" }, interactionSource = press) {
        SonoraLiquidGlassSurface(Modifier.size(size).onGloballyPositioned { bounds = it.boundsInRoot() },
            tier = LiquidGlassTier.LENS) {
            ProfileAvatar(uri, Modifier.fillMaxSize())
        }
    }
}

// The sibling crop provides blur. Suppress exploration of the underlying screen.
internal fun Modifier.profileBackdrop(menu: ProfileMenuState): Modifier =
    if (menu.mounted) clearAndSetSemantics {} else this

@Composable
internal fun ProfileGlass(menu: ProfileMenuState, content: @Composable () -> Unit) {
    val phase = menu.phase
    val reduced = menu.reduced()
    val motion = remember(menu) { ProfileGlassMotion(menu) }
    val focus = LocalFocusManager.current
    val panelFocus = remember { FocusRequester() }
    val source = LocalSonoraBackdropLayer.current
    val style = profileGlassStyle(Build.VERSION.SDK_INT, source == null || LocalReducedEffects.current || !glassIsActive())
    var panel by remember { mutableStateOf<Rect?>(null) }
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }
    BackHandler { menu.close() }
    LaunchedEffect(menu, phase) {
        focus.clearFocus(force = true)
        if (!menu.closing) panelFocus.requestFocus()
    }
    LaunchedEffect(motion, phase, reduced) { motion.animate(phase, reduced) }

    Box(Modifier.fillMaxSize().onGloballyPositioned { overlayOrigin = it.positionInRoot() }.semantics {
        dialog()
        isTraversalGroup = true
        paneTitle = "Account menu"
        dismiss { menu.close(); true }
    }) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = if (reduced) 1f else motion.scrim.value }
            .background(Color.Black.copy(style.scrimAlpha)).pointerInput(menu) { detectTapGestures { menu.close() } })
        Box(Modifier.align(Alignment.TopEnd).systemBarsPadding().imePadding().padding(horizontal = 16.dp)
            .widthIn(max = 340.dp).fillMaxWidth()) {
            // Keep insets, padding and scale out of the measured rectangle used for the pivot and crop.
            Box(Modifier.fillMaxWidth().onGloballyPositioned { panel = it.boundsInRoot() }) {
                val shape = RoundedCornerShape(28.dp)
                SonoraLiquidGlassSurface(
                    Modifier.fillMaxWidth().graphicsLayer {
                        transformOrigin = profileOrigin(menu.anchor, panel)
                        alpha = if (reduced) 1f else motion.opacity.value
                        scaleX = if (reduced) 1f else motion.scale.value
                        scaleY = scaleX
                        translationY = if (reduced) 0f else motion.liftDp.value.dp.toPx()
                    }.focusRequester(panelFocus).focusProperties { onExit = { cancelFocusChange() } }.focusGroup(),
                    shape = shape, tier = LiquidGlassTier.SURFACE, backdrop = source,
                    cropAlpha = if (reduced) null else menu.blur.asState(),
                    restingOrigin = panel?.takeIf { it.isFinite && !it.isEmpty }?.topLeft?.round(),
                ) {
                    // Keep Surface's touch interception and foreground defaults inside the glass clip.
                    Surface(color = Color.Transparent, contentColor = Color.White, content = content)
                }
            }
        }
        if (menu.closing) Box(Modifier.matchParentSize().pointerInput(menu) {
            // A second press can begin before the exit ends and finish after it. Reverse on down.
            detectTapGestures(onPress = { point ->
                val avatar = menu.anchor
                if (menu.closing && avatar != null && avatar.contains(point + overlayOrigin)) menu.show(avatar)
            })
        })
    }
}

@Composable
internal fun ProfileChip(content: @Composable () -> Unit) {
    SonoraLiquidGlassSurface(Modifier.size(40.dp), tier = LiquidGlassTier.LENS) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
internal fun ProfileEditButton(edit: () -> Unit) {
    IconButton(edit, Modifier.semantics { contentDescription = "Edit local profile" }) {
        ProfileChip { Glyph(Symbol.Edit, Modifier.size(18.dp)) }
    }
}

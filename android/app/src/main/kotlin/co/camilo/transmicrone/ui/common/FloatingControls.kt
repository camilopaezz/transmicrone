package co.camilo.transmicrone.ui.common

import android.os.Build
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import co.camilo.transmicrone.ui.Screen
import dev.chrisbanes.haze.*

internal val FloatingHeaderHeight = 52.dp

/** Samples about 2.6 % of the backdrop's pixels; a 20 dp blur hides the downsampling. */
internal val GlassInputScale: HazeInputScale = HazeInputScale.Fixed(.16f)
internal val GlassBlurRadius = 20.dp

/** Marks every live glass effect so instrumented tests can audit the blur budget. */
internal val GlassEffectKey = SemanticsPropertyKey<Unit>("GlassEffect")

/** The app-level blur switch: false under Ajustes → Reducir transparencia. */
val LocalGlassBlurAllowed = staticCompositionLocalOf { true }

private val LocalFloatingInsets = compositionLocalOf<WindowInsets> { WindowInsets(0, 0, 0, 0) }

@Composable
internal fun Modifier.floatingHeaderPadding(): Modifier =
    fillMaxWidth().windowInsetsPadding(LocalFloatingInsets.current.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
        .padding(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 4.dp)

@Composable
internal fun Modifier.floatingHorizontalPadding(): Modifier =
    fillMaxWidth().windowInsetsPadding(LocalFloatingInsets.current.only(WindowInsetsSides.Horizontal))
        .padding(horizontal = 20.dp)

private val LocalBackdrop = compositionLocalOf<HazeState?> { null }

/**
 * Captures only screen content, keeping the navigation controls out of the blur source.
 * The content slot is the screen's only haze source, attached only while blur is enabled;
 * controls and edge bands are its siblings, so nothing blurs itself.
 */
@Composable
internal fun FloatingScaffold(
    topBar: @Composable () -> Unit = {},
    bottomBar: @Composable () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    floatingActionButtonPosition: FabPosition = FabPosition.End,
    topEdgeVisible: () -> Boolean = { true },
    bottomEdge: Boolean = false,
    bottomEdgeVisible: () -> Boolean = { true },
    bottomEdgeHeight: Dp = 96.dp,
    contentWindowInsets: WindowInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout),
    // Drawn over the bars; a sibling of the content, so a glass sheet here can blur it.
    overlay: @Composable () -> Unit = {},
    content: @Composable (PaddingValues) -> Unit,
) {
    val statusHeight = contentWindowInsets.asPaddingValues().calculateTopPadding()
    // The screen's one blur switch: RenderEffect blur needs API 31, and riders can turn it off.
    val blurEnabled = Build.VERSION.SDK_INT >= 31 && LocalGlassBlurAllowed.current
    val backdrop = remember(blurEnabled) { HazeState(blurEnabled) }
    CompositionLocalProvider(
        LocalBackdrop provides backdrop,
        LocalFloatingInsets provides contentWindowInsets,
    ) {
        Scaffold(
            topBar = topBar, bottomBar = bottomBar, snackbarHost = snackbarHost,
            floatingActionButton = floatingActionButton,
            floatingActionButtonPosition = floatingActionButtonPosition,
            contentWindowInsets = contentWindowInsets,
        ) { padding ->
            // Keep system status icons over a clear background. Only the app controls overlap the list.
            Box(Modifier.fillMaxSize().windowInsetsPadding(contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))) {
                Box(Modifier.fillMaxSize().then(if (backdrop.blurEnabled) Modifier.hazeSource(backdrop) else Modifier)) {
                    content(PaddingValues(
                        start = 0.dp,
                        top = (padding.calculateTopPadding() - statusHeight).coerceAtLeast(0.dp),
                        end = 0.dp,
                        bottom = padding.calculateBottomPadding(),
                    ))
                }
                FloatingEdgeBand(true, topEdgeVisible(),
                    (padding.calculateTopPadding() - statusHeight).coerceAtLeast(0.dp) + 20.dp,
                    Modifier.align(Alignment.TopCenter), "scroll-edge-top")
                if (bottomEdge) FloatingEdgeBand(false, bottomEdgeVisible(),
                    maxOf(bottomEdgeHeight, padding.calculateBottomPadding()) + 20.dp,
                    Modifier.align(Alignment.BottomCenter), "scroll-edge-bottom")
            }
        }
        overlay()
    }
}

/**
 * A surface gradient without blur: a full-width blurred band would be the largest effect on the screen.
 * The cached gradient fades in the draw layer and leaves composition once hidden.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FloatingEdgeBand(top: Boolean, visible: Boolean, height: Dp, modifier: Modifier, tag: String) {
    val surface = MaterialTheme.colorScheme.surface
    val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
    val brush = remember(surface, top) {
        Brush.verticalGradient(*if (top) arrayOf(
            0f to surface, .5f to surface.copy(alpha = .9f), 1f to Color.Transparent,
        ) else arrayOf(
            0f to Color.Transparent, .5f to surface.copy(alpha = .9f), 1f to surface,
        ))
    }
    AnimatedVisibility(visible, modifier, enter = fadeIn(fade), exit = fadeOut(fade)) {
        Box(Modifier.fillMaxWidth().height(height).testTag(tag).background(brush))
    }
}

/** Clip the backdrop blur to each control, leaving the space between controls transparent. */
@OptIn(ExperimentalSharedTransitionApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FloatingControlSurface(
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    blurred: Boolean = true,
    sharedKey: Any? = null,
    fill: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    content: @Composable () -> Unit,
) {
    val shared = LocalSharedTransitionScope.current
    val visibility = LocalNavAnimatedScope.current
    val morphEnabled = LocalMorphEnabled.current
    // Solid state attaches no effect: blur switched off, inline placement, or a morph in progress
    // (the transition overlay has no haze source).
    val backdrop = LocalBackdrop.current?.takeIf { it.blurEnabled }
    val source = if (blurred && !(sharedKey != null && shared?.isTransitionActive == true)) backdrop else null
    val colors = MaterialTheme.colorScheme
    val rim = remember(colors.surface, colors.surfaceContainerHigh, colors.outlineVariant) {
        val highlight = if (colors.surface.luminance() < .5f) .55f else .85f
        Brush.verticalGradient(listOf(
            lerp(colors.surfaceContainerHigh, Color.White, .55f).copy(alpha = highlight),
            Color.Transparent,
            colors.outlineVariant.copy(alpha = .25f),
        ))
    }
    val spatialSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Rect>()
    val sharedModifier = if (sharedKey != null && shared != null && visibility != null && morphEnabled) with(shared) {
        Modifier.sharedBounds(
            rememberSharedContentState(sharedKey),
            visibility,
            enter = EnterTransition.None,
            exit = ExitTransition.None,
            boundsTransform = BoundsTransform { _, _ -> spatialSpec },
            resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            clipInOverlayDuringTransition = OverlayClip(shape),
        )
    } else Modifier
    val style = remember(colors.surface, fill) {
        HazeStyle(
            backgroundColor = colors.surface,
            tint = HazeTint(fill.copy(alpha = .60f)),
            blurRadius = GlassBlurRadius,
            noiseFactor = 0f,
        )
    }
    val effect = if (source != null) Modifier.clip(shape)
        .hazeEffect(source, style) { inputScale = GlassInputScale }
        .semantics { this[GlassEffectKey] = Unit }
    else Modifier
    Surface(
        modifier = modifier.then(sharedModifier).then(effect),
        shape = shape,
        color = if (source != null) Color.Transparent else fill,
        contentColor = colors.onSurface,
        border = BorderStroke(1.dp, rim),
        content = content,
    )
}

/** Holds still between pushed screens; fades in and out against home, which has no back circle. */
@Composable
internal fun FloatingBackButton(label: String, onBack: () -> Unit) {
    val fromHome = LocalNavPeer.current == Screen.HOME
    FloatingControlSurface(if (fromHome) Modifier.navQuickEnterExit() else Modifier,
        sharedKey = if (fromHome) null else HeaderBackKey) {
        IconButton(onClick = onBack, modifier = Modifier.size(FloatingHeaderHeight)) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, label)
        }
    }
}

@Composable
internal fun FloatingScreenHeader(title: String, backLabel: String, onBack: () -> Unit) {
    Row(
        Modifier.floatingHeaderPadding(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FloatingBackButton(backLabel, onBack)
        FloatingControlSurface(Modifier.weight(1f, fill = false), sharedKey = HeaderTitleKey) {
            MorphContent {
                Box(Modifier.heightIn(min = FloatingHeaderHeight).padding(horizontal = 16.dp, vertical = 12.dp),
                    contentAlignment = Alignment.CenterStart) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** Reserves its own space in Scaffold, including when the keyboard opens. */
@Composable
internal fun FloatingActionPanel(inline: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val insets = if (inline) Modifier else Modifier
        .windowInsetsPadding(LocalFloatingInsets.current.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
        .imePadding()
    Box(Modifier.fillMaxWidth().then(insets).padding(horizontal = if (inline) 0.dp else 20.dp, vertical = 12.dp)) {
        FloatingControlSurface(shape = MaterialTheme.shapes.extraLarge, blurred = !inline) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

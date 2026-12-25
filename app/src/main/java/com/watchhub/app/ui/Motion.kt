@file:OptIn(ExperimentalSharedTransitionApi::class)

package com.watchhub.app.ui

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.animateColor
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.rememberTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/*
 * The app's motion: pages that grow out of the card that opened them, cards that give under the
 * finger, pills that slide, charts that draw themselves once.
 */

private val LocalShared = compositionLocalOf<SharedTransitionScope?> { null }
private val LocalVisibility = compositionLocalOf<AnimatedVisibilityScope?> { null }

private val CARD_RADIUS = 24.dp

/**
 * Shows a list ([target] null) or one of its pages. A page wrapped in [MorphPage] grows out of the
 * element marked with [morph] under the same key and shrinks back into it, following the finger
 * during a back gesture. The list keeps its scroll position while a page is open.
 */
@Composable
fun <T : Any> MorphHost(target: T?, onBack: () -> Unit, modifier: Modifier = Modifier, content: @Composable (T?) -> Unit) {
    val state = remember { SeekableTransitionState<T?>(target) }
    val transition = rememberTransition(state, label = "pages")
    val scope = rememberCoroutineScope()
    val saved = rememberSaveableStateHolder()

    LaunchedEffect(target) { state.animateTo(target) }
    PredictiveBackHandler(enabled = target != null) { events ->
        try {
            // The page shrinks part of the way with the finger; letting go finishes it.
            events.collect { state.seekTo(it.progress * 0.5f, targetState = null) }
            onBack()
        } catch (e: CancellationException) {
            scope.launch {
                val stay = state.currentState
                animate(state.fraction, 0f, animationSpec = tween(180)) { v, _ ->
                    launch { if (v > 0f) state.seekTo(v) else state.snapTo(stay) }
                }
            }
            throw e
        }
    }

    // Clipped, so a card on its way out never draws over the bottom bar.
    SharedTransitionLayout(modifier.fillMaxSize().clipToBounds()) {
        CompositionLocalProvider(LocalShared provides this) {
            transition.AnimatedContent(
                transitionSpec = {
                    if (targetState != null) fadeIn(tween(200)).togetherWith(fadeOut(tween(180)))
                    else fadeIn(tween(240, delayMillis = 80)).togetherWith(fadeOut(tween(200)))
                },
            ) { page ->
                CompositionLocalProvider(LocalVisibility provides this) {
                    if (page == null) saved.SaveableStateProvider("list") { content(null) } else content(page)
                }
            }
        }
    }
}

/** Marks a card or row as the place the page with the same [key] opens from. */
@Composable
fun Modifier.morph(key: String, radius: Dp = CARD_RADIUS): Modifier = shared(key, atRest = radius, away = 0.dp)

/** A full page that opens out of the element marked with the same [key]. */
@Composable
fun MorphPage(key: String, radius: Dp = CARD_RADIUS, content: @Composable () -> Unit) {
    // Fade the transition surface out to reveal the same backdrop as the system bars.
    val color = LocalVisibility.current?.transition?.animateColor({ tween(320) }, label = "page") {
        if (it == EnterExitState.Visible) Color.Transparent else Palette.CardHigh
    }
    Box(
        Modifier.shared(key, atRest = 0.dp, away = radius).fillMaxSize()
            .drawBehind { drawRect(color?.value ?: Color.Transparent) },
    ) { content() }
}

@Composable
private fun Modifier.shared(key: String, atRest: Dp, away: Dp): Modifier {
    val shared = LocalShared.current ?: return this
    val visibility = LocalVisibility.current ?: return this
    val corner = visibility.transition.animateDp({ tween(320, easing = FastOutSlowInEasing) }, label = "corner") {
        if (it == EnterExitState.Visible) atRest else away
    }
    val clip = remember(corner) { RoundedClip(corner) }
    return with(shared) {
        this@shared.sharedBounds(
            rememberSharedContentState(key), visibility,
            enter = fadeIn(tween(220, delayMillis = 40)),
            exit = fadeOut(tween(180)),
            boundsTransform = { _, _ -> spring(dampingRatio = 0.88f, stiffness = 340f, visibilityThreshold = Rect.VisibilityThreshold) },
            resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
            clipInOverlayDuringTransition = clip,
        )
    }
}

private class RoundedClip(private val corner: State<Dp>) : SharedTransitionScope.OverlayClip {
    private val path = Path()
    override fun getClipPath(
        sharedContentState: SharedTransitionScope.SharedContentState, bounds: Rect, layoutDirection: LayoutDirection, density: Density,
    ): Path {
        val r = with(density) { corner.value.toPx() }
        path.reset()
        path.addRoundRect(RoundRect(bounds, CornerRadius(r)))
        return path
    }
}

/** A tappable surface that gives slightly under the finger. */
@Composable
fun Modifier.pressable(radius: Dp = CARD_RADIUS, onClick: () -> Unit): Modifier {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(dampingRatio = 0.6f, stiffness = 500f), label = "press")
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clip(RoundedCornerShape(radius))
        .clickable(source, LocalIndication.current, onClick = onClick)
}

/** Draws the pill behind the chosen one of [count] equal options; it stretches as it slides. */
@Composable
fun Modifier.slidingPill(selected: Int, count: Int, color: Color, inset: Dp = 0.dp): Modifier {
    val lead by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.85f, stiffness = 700f), label = "lead")
    val trail by animateFloatAsState(selected.toFloat(), spring(dampingRatio = 0.9f, stiffness = 280f), label = "trail")
    return drawBehind {
        val slot = size.width / count
        val pad = inset.toPx()
        val from = minOf(lead, trail) * slot + pad
        val to = (maxOf(lead, trail) + 1) * slot - pad
        val h = size.height - pad * 2
        // Track the moving edge so the reflection sweeps across the lens as it stretches.
        val glint = (.27f + (lead - trail) * .3f).coerceIn(.08f, .6f)
        val sheen = Brush.linearGradient(
            0f to color.copy(alpha = .85f), glint to Color.White,
            .72f to Color(0xBFC3D0E0), 1f to Color(0xF5FCFDFF),
            start = Offset(from, pad), end = Offset(to, h + pad),
        )
        drawRoundRect(sheen, Offset(from, pad), Size(to - from, h), CornerRadius(h / 2))
    }
}

/** 0 to 1, once, for a chart drawing itself in. Scrolling away and back doesn't replay it. */
@Composable
fun rememberDrawIn(millis: Int = 800): State<Float> {
    var done by rememberSaveable { mutableStateOf(false) }
    val a = remember { Animatable(if (done) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!done) a.animateTo(1f, tween(millis, delayMillis = 120, easing = FastOutSlowInEasing))
        done = true
    }
    return a.asState()
}

/** How far bar [i] of [n] has grown when the whole chart is at [t]: each starts a little after the last. */
fun stagger(t: Float, i: Int, n: Int): Float = (t * 1.6f - 0.6f * i / n.coerceAtLeast(1)).coerceIn(0f, 1f)

/** Softly pulsing blanks in the shape of cards, while a page loads. */
@Composable
fun LoadingCards(modifier: Modifier = Modifier) {
    val pulse by rememberInfiniteTransition(label = "loading").animateFloat(
        0.45f, 1f, infiniteRepeatable(tween(800, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "pulse",
    )
    Column(modifier.graphicsLayer { alpha = pulse }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (h in listOf(230, 170, 260)) Box(
            Modifier.fillMaxWidth().height(h.dp).clip(RoundedCornerShape(CARD_RADIUS)).background(Palette.Card),
        )
    }
}

/** One short reveal per saved screen. Layer transforms keep the layout stable. */
@Composable
internal fun Modifier.reveal(delayMs: Int = 0): Modifier {
    var shown by rememberSaveable { mutableStateOf(false) }
    val phase = remember { Animatable(if (shown) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!shown) {
            phase.animateTo(1f, tween(420, delayMillis = delayMs, easing = FastOutSlowInEasing))
            shown = true
        }
    }
    return graphicsLayer {
        val rest = 1f - phase.value
        alpha = phase.value
        translationY = 18.dp.toPx() * rest
        scaleX = 1f - .035f * rest
        scaleY = scaleX
    }
}
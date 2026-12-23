package com.watchhub.app.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A capsule with a white pill that slides to the current tab. */
@Composable
fun BottomBar(items: List<Pair<String, ImageVector>>, selected: Int, onSelect: (Int) -> Unit) {
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth().background(Palette.Bg).padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 8.dp)
            .clip(CircleShape).background(Palette.Card).border(1.dp, Palette.Border, CircleShape)
            .slidingPill(selected, items.size, Palette.Text, inset = 5.dp),
    ) {
        items.forEachIndexed { i, (label, icon) ->
            val on = i == selected
            val tint by animateColorAsState(if (on) Palette.Bg else Palette.Muted, tween(220), label = "navTint")
            val scale by animateFloatAsState(if (on) 1.08f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "navIcon")
            Column(
                Modifier.weight(1f)
                    .clickable(remember { MutableInteractionSource() }, null, role = Role.Tab) {
                        if (!on) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onSelect(i)
                    }
                    .semantics { this.selected = on }
                    .padding(vertical = 11.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp).graphicsLayer { scaleX = scale; scaleY = scale; translationY = (1f - scale) * 14.dp.toPx() })
                Spacer(Modifier.height(3.dp))
                Text(label.uppercase(), color = tint, fontSize = 12.sp, lineHeight = 16.sp, fontFamily = Mono, letterSpacing = 0.5.sp, maxLines = 1)
            }
        }
    }
}

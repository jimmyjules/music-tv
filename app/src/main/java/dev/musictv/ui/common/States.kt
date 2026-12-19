package dev.musictv.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Button
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import dev.musictv.R
import dev.musictv.ui.theme.CardShape
import dev.musictv.ui.theme.Dims
import dev.musictv.ui.theme.MusicColors

/** Generic loading state for one-shot loads. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Error(val message: String?) : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
}

@Composable
fun Spinner(modifier: Modifier = Modifier, size: Dp = 48.dp) {
    val t = rememberInfiniteTransition(label = "spin")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing)), label = "angle")
    Canvas(modifier.size(size)) {
        drawArc(
            color = MusicColors.Accent,
            startAngle = angle,
            sweepAngle = 270f,
            useCenter = false,
            style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round),
        )
    }
}

@Composable
fun LoadingState(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Spinner() }
}

/** Shimmer-like placeholder shelves shown while home/browse pages load. */
@Composable
fun ShelfPlaceholder(rows: Int = 2, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(0.25f, 0.6f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "alpha")
    Column(modifier.padding(horizontal = Dims.ScreenPaddingH, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        repeat(rows) {
            Box(Modifier.width(220.dp).height(22.dp).alpha(a).background(MusicColors.SurfaceVariant, CardShape))
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                repeat(6) {
                    Box(Modifier.size(Dims.CardSize).alpha(a).background(MusicColors.SurfaceVariant, CardShape))
                }
            }
        }
    }
}

@Composable
fun ErrorState(message: String?, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val fr = remember { FocusRequester() }
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(stringResource(R.string.error_title), style = MaterialTheme.typography.headlineSmall)
        if (!message.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                message.take(300),
                style = MaterialTheme.typography.bodyMedium,
                color = MusicColors.OnSurfaceDim,
                textAlign = TextAlign.Center,
                maxLines = 4,
            )
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = onRetry, modifier = Modifier.focusRequester(fr)) { Text(stringResource(R.string.retry)) }
    }
    LaunchedEffect(Unit) { fr.safeRequest() }
}

@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) {
    Column(
        modifier.fillMaxWidth().padding(48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(text, style = MaterialTheme.typography.titleMedium, color = MusicColors.OnSurfaceDim, textAlign = TextAlign.Center)
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            action()
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, horizontalPadding: Dp = Dims.ScreenPaddingH) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        maxLines = 1,
        modifier = modifier.padding(start = horizontalPadding, end = horizontalPadding, top = 8.dp, bottom = 10.dp),
    )
}

fun formatDuration(ms: Long): String {
    if (ms <= 0) return "0:00"
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

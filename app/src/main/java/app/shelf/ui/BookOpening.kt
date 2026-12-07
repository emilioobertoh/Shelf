package app.shelf.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp

/**
 * The book being opened: its cover, decoded up front so both screens draw it from the first
 * frame, and the reader's page colour, which the cover sits on.
 */
class Opening(val title: String, val cover: ImageBitmap?, val background: Color)

/**
 * In the library, while the book loads: the page colour fades in over the screen and the
 * cover grows into the centre. The reader then draws the same cover in the same place.
 */
@Composable
fun BookOpeningOverlay(opening: Opening) {
    val shown = remember(opening) { Animatable(0f) }
    LaunchedEffect(opening) { shown.animateTo(1f, tween(OPENING_IN_MS, easing = LinearOutSlowInEasing)) }
    val t = shown.value
    Scene(
        opening,
        backgroundAlpha = t,
        coverAlpha = t,
        coverScale = 0.9f + 0.1f * t,
        blur = 0f,
    )
}

/**
 * In the reader: the camera moves into the middle of the cover as soon as the reader shows,
 * while the cover blurs, so the page loads during the zoom. The blurred cover stays until the
 * first page is drawn ([pageReady]), then fades to show it. Calls [onDone] at the end.
 */
@Composable
fun BookOpeningReveal(opening: Opening, pageReady: Boolean, onDone: () -> Unit) {
    val zoom = remember { Animatable(0f) }
    val fade = remember { Animatable(0f) }
    LaunchedEffect(Unit) { zoom.animateTo(1f, tween(ZOOM_MS, easing = FastOutSlowInEasing)) }
    LaunchedEffect(pageReady) {
        if (!pageReady) return@LaunchedEffect
        // Let the zoom get going first, so a page that's ready at once still gets the effect.
        snapshotFlow { zoom.value }.first { it >= 0.45f }
        fade.animateTo(1f, tween(FADE_MS, easing = LinearOutSlowInEasing))
        onDone()
    }
    val z = zoom.value
    val f = fade.value
    Scene(
        opening,
        backgroundAlpha = 1f - f,
        coverAlpha = (1f - 0.3f * z) * (1f - f),
        coverScale = 1f + 2.6f * z,
        blur = 28f * z,
    )
}

@Composable
private fun Scene(opening: Opening, backgroundAlpha: Float, coverAlpha: Float, coverScale: Float, blur: Float) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = backgroundAlpha }.background(opening.background))
        val shape = RoundedCornerShape(6.dp)
        Box(
            Modifier
                .width(min(maxWidth * 0.52f, 260.dp))
                .aspectRatio(2f / 3f)
                .graphicsLayer {
                    scaleX = coverScale
                    scaleY = coverScale
                    alpha = coverAlpha
                }
                .blur(blur.dp, BlurredEdgeTreatment.Unbounded)
                .shadow(12.dp, shape)
                .clip(shape),
        ) {
            val cover = opening.cover
            if (cover != null) {
                Image(cover, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color(0xFFD9DEE6), Color(0xFF9AA6B8))))
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(opening.title, color = Color(0xFF26303D), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

/** How long the cover takes to come up in the library. Opening waits at least this long. */
const val OPENING_IN_MS = 180

/** The zoom into the cover, which runs while the reader loads the first page. */
private const val ZOOM_MS = 600

/** The blurred cover fading to show the page. */
private const val FADE_MS = 280

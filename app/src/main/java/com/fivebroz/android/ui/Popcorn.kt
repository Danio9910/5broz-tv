package com.fivebroz.android.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fivebroz.android.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

/** Animations off in the system settings: the pictures stay still. */
@Composable
private fun motionOn(): Boolean {
    val cr = LocalContext.current.contentResolver
    return remember { runCatching { android.provider.Settings.Global.getFloat(cr, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) > 0f }
}

// The popcorn picture is 436 × 661; where its kernels sit (x, y, radius), in those units.
private const val PW = 436f
private const val PH = 661f
private val KERNELS = listOf(Triple(204f, 72f, 27f), Triple(154f, 125f, 26f), Triple(299f, 150f, 26f), Triple(89f, 190f, 24f))
private val KERNEL_ART = listOf(R.drawable.art_pop_k0, R.drawable.art_pop_k1, R.drawable.art_pop_k2, R.drawable.art_pop_k3)
// each kernel's flight: sideways drift and height (in picture units), its spin, and when it leaves
private data class Flight(val dx: Float, val up: Float, val spin: Float, val start: Float, val out: Boolean = false)
private val FLIGHTS = listOf(
    Flight(-30f, 230f, -220f, 0.10f),
    Flight(-120f, 170f, 260f, 0.18f),
    Flight(90f, 200f, -300f, 0.14f),
    // this one misses the bucket: lands beside it and rolls off
    Flight(-190f, 120f, 420f, 0.24f, out = true),
)

/**
 * A bucket of popcorn that pops: the bucket dips and springs, a few kernels fly out in arcs and drop
 * back (one misses and rolls away). It plays when it appears, again on a tap, and now and then a
 * single kernel hops on its own. Still when the system's animations are off.
 */
@Composable
fun PopcornArt(width: Dp, modifier: Modifier = Modifier) {
    val on = motionOn()
    val h = width * (PH / PW)
    val unit = with(LocalDensity.current) { width.toPx() / PW }
    val burst = remember { Animatable(0f) }
    val hop = remember { Animatable(0f) }
    var hopper by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val pop: () -> Unit = {
        if (on) scope.launch {
            burst.snapTo(0f)
            burst.animateTo(1f, tween(1500, easing = LinearEasing))
            burst.snapTo(0f)
        }
    }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        delay(350)
        pop()
        // now and then one kernel hops, so the empty screen feels alive without fuss
        while (true) {
            delay(8000)
            if (burst.value == 0f) {
                hopper = (hopper + 1) % 3
                hop.snapTo(0f)
                hop.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
                hop.snapTo(0f)
            }
        }
    }
    val t = burst.value
    // the bucket: a dip, a spring up, settle (squash and stretch from its base)
    val squash = when {
        t <= 0f -> 1f
        t < 0.10f -> 1f - 0.07f * (t / 0.10f)
        t < 0.24f -> 0.93f + 0.11f * ((t - 0.10f) / 0.14f)
        t < 0.45f -> 1.04f - 0.04f * ((t - 0.24f) / 0.21f)
        else -> 1f
    }
    val heapLift = if (t in 0.10f..0.45f) sin(((t - 0.10f) / 0.35f) * PI).toFloat() * 4f else 0f
    Box(
        modifier
            .size(width, h)
            .clickable(remember { MutableInteractionSource() }, indication = null) { pop() },
    ) {
        val bucketLayer = Modifier.fillMaxSize().graphicsLayer {
            scaleY = squash
            scaleX = 1f + (1f - squash) * 0.6f
            transformOrigin = TransformOrigin(0.5f, 1f)
        }
        Image(painterResource(R.drawable.art_pop_heap), null, Modifier.fillMaxSize().graphicsLayer {
            scaleY = squash
            transformOrigin = TransformOrigin(0.5f, 1f)
            translationY = -heapLift * unit
        })
        Image(painterResource(R.drawable.art_pop_bucket), null, bucketLayer)
        // the kernels: at rest they sit exactly on their own spot in the heap, so nothing shows
        KERNELS.forEachIndexed { i, (kx, ky, r) ->
            val f = FLIGHTS[i]
            val local = when {
                t > 0f -> ((t - f.start) / 0.62f).coerceIn(0f, 1f)
                hop.value > 0f && i == hopper -> hop.value
                else -> 0f
            }
            if (local <= 0f || local >= 1f) return@forEachIndexed
            val small = hop.value > 0f && t == 0f
            val dx = if (small) f.dx * 0.25f else f.dx
            val up = if (small) f.up * 0.35f else f.up
            // an arc up and back down; the one that misses carries on down beside the bucket
            val x = kx + dx * local + if (f.out && local > 0.55f) -40f * (local - 0.55f) / 0.45f else 0f
            val arc = 4f * local * (1f - local)
            val y = if (f.out && !small) ky - up * arc + 520f * local * local else ky - up * arc
            val fade = if (f.out && !small) (1f - ((local - 0.8f) / 0.2f).coerceIn(0f, 1f)) else 1f
            Image(
                painterResource(KERNEL_ART[i]), null,
                Modifier
                    .size(width * (2 * r / PW))
                    .graphicsLayer {
                        translationX = (x - r) * unit
                        translationY = (y - r) * unit
                        rotationZ = f.spin * local * (if (small) 0.4f else 1f)
                        alpha = fade
                    },
            )
        }
    }
}

/**
 * The clapperboard; [snap] changing claps it shut — the arm swings down onto the board, a little
 * shake, and back open. For «فاجئني».
 */
@Composable
fun ClapperArt(width: Dp, snap: Int, modifier: Modifier = Modifier) {
    val on = motionOn()
    val angle = remember { Animatable(0f) }
    val shake = remember { Animatable(0f) }
    LaunchedEffect(snap) {
        if (snap == 0 || !on) return@LaunchedEffect
        angle.animateTo(14f, tween(140, easing = FastOutSlowInEasing))
        launch { shake.snapTo(1f); shake.animateTo(0f, spring(dampingRatio = Spring.DampingRatioHighBouncy, stiffness = Spring.StiffnessMedium)) }
        delay(260)
        angle.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
    }
    // the picture is 462 × 486, the hinge at (40, 156.5)
    Box(modifier.size(width, width * (486f / 462f)).graphicsLayer { rotationZ = shake.value * 2.5f }) {
        Image(painterResource(R.drawable.art_clap_body), null, Modifier.fillMaxSize())
        Image(painterResource(R.drawable.art_clap_arm), null, Modifier.fillMaxSize().graphicsLayer {
            rotationZ = angle.value
            transformOrigin = TransformOrigin(40f / 462f, 156.5f / 486f)
        })
    }
}

/** An empty screen with something warm in it: the popcorn, a title and a line on what to do. */
@Composable
fun EmptyArt(title: String, hint: String? = null, modifier: Modifier = Modifier) {
    val tv = LocalIsTv.current
    Column(modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PopcornArt(if (tv) 150.dp else 110.dp)
        VSpace(16.dp)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (hint != null) {
            VSpace(6.dp)
            Text(hint, color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
        }
    }
}

/** «نشاهد الليلة»: the popcorn with the clapperboard, floating gently beside the title. */
@Composable
fun TonightArt(width: Dp, modifier: Modifier = Modifier) {
    val on = motionOn()
    val drift = remember { Animatable(0f) }
    LaunchedEffect(on) {
        if (!on) return@LaunchedEffect
        while (true) {
            drift.animateTo(1f, tween(2600, easing = FastOutSlowInEasing))
            drift.animateTo(0f, tween(2600, easing = FastOutSlowInEasing))
        }
    }
    Image(
        painterResource(R.drawable.art_popclap), null,
        modifier.size(width, width * (573f / 680f)).graphicsLayer {
            translationY = -drift.value * 6f * density
            rotationZ = (drift.value - 0.5f) * 2f
        },
    )
}

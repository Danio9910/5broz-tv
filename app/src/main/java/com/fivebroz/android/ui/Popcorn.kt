package com.fivebroz.android.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.fivebroz.android.R

/** A bucket of popcorn, still (the picture is 436 × 661). */
@Composable
fun PopcornArt(width: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.art_pop_full), null, modifier.size(width, width * (661f / 436f)))
}

/** The clapperboard, still (462 × 486); for «فاجئني». */
@Composable
fun ClapperArt(width: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.art_clap_full), null, modifier.size(width, width * (486f / 462f)))
}

/** An empty screen with something warm in it: a small popcorn, a title and a line on what to do. */
@Composable
fun EmptyArt(title: String, hint: String? = null, modifier: Modifier = Modifier) {
    val tv = LocalIsTv.current
    Column(modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PopcornArt(if (tv) 84.dp else 64.dp)
        VSpace(14.dp)
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        if (hint != null) {
            VSpace(6.dp)
            Text(hint, color = C.Muted, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 360.dp))
        }
    }
}

/** «نشاهد الليلة»: the popcorn with the clapperboard, still, beside the title (680 × 573). */
@Composable
fun TonightArt(width: Dp, modifier: Modifier = Modifier) {
    Image(painterResource(R.drawable.art_popclap), null, modifier.size(width, width * (573f / 680f)))
}

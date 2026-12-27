package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fivebroz.android.data.Api
import com.fivebroz.android.data.Preview
import com.fivebroz.android.data.Row

/** «قسم الرعب»: sub-genre rows with their real totals, loaded only when opened. */
@Composable
fun HorrorScreen(onOpen: (Preview) -> Unit, onBack: () -> Unit) {
    var rows by remember { mutableStateOf<List<Row>?>(null) }
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(tick) { rows = Api.horror() }
    val g = gutter()
    Box(Modifier.fillMaxSize().background(C.Ink950)) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = if (LocalIsTv.current) 28.dp else 8.dp, bottom = 40.dp),
        ) {
            item("title") {
                Column(Modifier.padding(horizontal = g)) {
                    PageTitle("قسم الرعب")
                    val loaded = rows
                    Text(
                        when {
                            loaded == null -> "نجهّز الصفوف…"
                            loaded.isEmpty() -> "ما وصلنا شيء، جرّب مرة ثانية"
                            else -> loaded.joinToString(" · ") { "${it.title} ${it.total}" }
                        },
                        color = C.Paper.copy(alpha = 0.6f),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 18.dp),
                    )
                }
            }
            val loaded = rows
            when {
                loaded == null -> item("sk") { SkeletonRows(g, 4) }
                loaded.isEmpty() -> item("retry") {
                    Focusable({ rows = null; tick++ }, Modifier.padding(horizontal = g), RoundedCornerShape(50)) { f ->
                        Text(
                            "حاول مرة ثانية",
                            Modifier
                                .background(if (f) C.Paper else C.Paper.copy(alpha = 0.12f), RoundedCornerShape(50))
                                .padding(horizontal = 22.dp, vertical = 12.dp),
                            color = if (f) C.Ink950 else C.Paper,
                            style = MaterialTheme.typography.titleSmall,
                        )
                    }
                }
                else -> itemsIndexed(loaded, key = { _, r -> r.title }) { _, row ->
                    PosterRow(
                        if (row.total > 0) "${row.title} · ${row.total}" else row.title,
                        row.items, onOpen, g, more = row.more,
                    )
                }
            }
        }
        if (!LocalIsTv.current) {
            Focusable(onBack, Modifier.statusBarsPadding().padding(12.dp), shape = CircleShape, lift = 1f, ring = false) {
                Box(Modifier.padding(8.dp)) { Ic(Icons.Back, 20.dp) }
            }
        }
    }
}

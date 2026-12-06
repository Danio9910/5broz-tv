package com.fivebroz.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.fivebroz.android.data.Db
import com.fivebroz.android.data.Prefs
import com.fivebroz.android.data.Preview
import com.fivebroz.android.data.Profile
import kotlinx.coroutines.launch

/**
 * «رشّحه»: send a title to «ترشيحات الأعضاء» of the members you pick (or everyone), with a word.
 * A bottom sheet on touch, a centred glass panel on TV — like the other sheets.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RecommendSheet(item: Preview, onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var people by remember { mutableStateOf<List<Profile>>(emptyList()) }
    LaunchedEffect(Unit) {
        val me = Prefs.profileId
        people = runCatching { Db.profiles() }.getOrDefault(emptyList()).filter { it.id != me && !it.isKids }
    }
    var picked by remember { mutableStateOf(setOf<String>()) } // empty = everyone
    var note by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    val body: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 18.dp)) {
            Text("رشّح «${item.name}»", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            Text("يطلع لهم في «ترشيحات الأعضاء» على الرئيسية", color = C.Muted, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(14.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PickChip("الكل", picked.isEmpty()) { picked = emptySet() }
                people.forEach { p ->
                    PickChip(p.name, p.id in picked) { picked = if (p.id in picked) picked - p.id else picked + p.id }
                }
            }
            Spacer(Modifier.height(14.dp))
            Field(note, { note = it.take(140) }, "كلمة لهم (اختياري): لازم تشوفه 🔥", {}, Modifier.fillMaxWidth(), plainText = true, center = false)
            Spacer(Modifier.height(16.dp))
            GoldButton(
                if (sending) "…" else if (picked.isEmpty()) "رشّحه للكل" else "رشّحه",
                {
                    if (!sending) {
                        sending = true
                        scope.launch {
                            val ok = Db.recommend(item, picked.toList(), note)
                            ItemEvents.toast = if (ok) "وصل ترشيحك ✓" else "ما قدرنا نرسله، جرّب مرة ثانية"
                            sending = false
                            if (ok) onDismiss()
                        }
                    }
                },
                Modifier.fillMaxWidth(), fill = true,
            )
        }
    }
    if (LocalIsTv.current) {
        Dialog(onDismissRequest = onDismiss) {
            Box(Modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(18.dp)).glass(RoundedCornerShape(18.dp), 1.7f).padding(top = 20.dp)) { body() }
        }
    } else {
        ModalBottomSheet(onDismissRequest = onDismiss, containerColor = C.Ink900) { Box(Modifier.navigationBarsPadding()) { body() } }
    }
}

@Composable
private fun PickChip(label: String, on: Boolean, onClick: () -> Unit) {
    Focusable(onClick, Modifier, RoundedCornerShape(50), lift = 1f) {
        Text(
            label,
            Modifier
                .background(if (on) C.Gold.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.06f), RoundedCornerShape(50))
                .border(1.dp, if (on) C.Gold.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.12f), RoundedCornerShape(50))
                .padding(horizontal = 16.dp, vertical = 9.dp),
            color = if (on) C.Gold else C.Paper, style = MaterialTheme.typography.labelLarge,
        )
    }
}

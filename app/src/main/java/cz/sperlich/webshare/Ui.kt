@file:OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package cz.sperlich.webshare

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

fun emojiFor(item: Item): String = when {
    item.isVideo && item.isSeries -> "📺"
    item.isVideo -> "🎬"
    item.isAudio -> "🎵"
    item.f.type in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic") -> "🖼️"
    item.f.type in setOf("zip", "rar", "7z", "tar", "gz", "iso") -> "🗜️"
    item.f.type in setOf("pdf", "doc", "docx", "epub", "mobi", "txt", "odt", "xls", "xlsx") -> "📄"
    item.f.type in setOf("srt", "sub", "ass", "ssa", "vtt") -> "💬"
    item.f.type in setOf("apk", "exe", "msi") -> "📦"
    else -> "📁"
}

fun ratingPct(f: WsFile): Int? {
    val all = f.positive + f.negative
    return if (all > 0) f.positive * 100 / all else null
}

@Composable
fun Tag(text: String, color: Color, modifier: Modifier = Modifier) {
    Text(
        text,
        color = Color.White,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = modifier.background(color, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

@Composable
fun ItemTags(item: Item, showQuality: Boolean = false) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item.episode?.let { Tag("S%02d E%02d".format(it.first, it.second), MaterialTheme.colorScheme.tertiary) }
        if (item.episode == null && item.seasonPack && item.isVideo) Tag("Série", MaterialTheme.colorScheme.tertiary)
        if (showQuality && item.isVideo && item.quality.isNotEmpty()) Tag(item.quality, qualityColor(item.quality))
        if (item.isVideo && item.lang.isNotEmpty()) Tag(item.lang, langColor(item.lang))
        item.year?.let { Tag(it.toString(), Color(0xFF546E7A)) }
        if (item.f.password) Tag("🔒 heslo", Color(0xFF424242))
    }
}

/** Náhled se značkou kvality a velikostí. Bez obrázku ukáže barevný přechod s ikonou typu. */
@Composable
fun Thumb(item: Item, modifier: Modifier, big: Boolean = false) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .clip(RoundedCornerShape(if (big) 20.dp else 12.dp))
            .background(Brush.linearGradient(listOf(cs.primaryContainer, cs.tertiaryContainer))),
        contentAlignment = Alignment.Center,
    ) {
        Text(emojiFor(item), fontSize = if (big) 56.sp else 28.sp)
        if (item.f.img.isNotEmpty()) {
            AsyncImage(
                model = item.f.img,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
            )
        }
        if (item.isVideo && Watched.has(LocalContext.current, listOf(item))) WatchedBadge(Modifier.align(Alignment.BottomStart))
        if (item.isVideo && item.quality.isNotEmpty()) {
            Tag(item.quality, qualityColor(item.quality), Modifier.align(Alignment.TopStart).padding(5.dp))
        }
        if (!big) {
            Text(
                humanSize(item.f.size),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(5.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 5.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
fun ResultCard(item: Item, fav: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().focusRing(MaterialTheme.shapes.medium),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerLow),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Thumb(item, Modifier.width(132.dp).height(74.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.f.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { ItemTags(item) }
                    ratingPct(item.f)?.let {
                        Text(
                            "★ $it %",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.tertiary,
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
            }
            if (fav) {
                Icon(
                    Icons.Filled.Favorite, null,
                    tint = cs.primary,
                    modifier = Modifier.padding(start = 6.dp).size(16.dp),
                )
            }
        }
    }
}

@Composable
fun SkeletonList() {
    val t = rememberInfiniteTransition(label = "nacitani")
    val a by t.animateFloat(
        initialValue = 0.4f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse), label = "alfa",
    )
    val c = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f * a)
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        repeat(6) {
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow).padding(10.dp)
            ) {
                Box(Modifier.width(132.dp).height(74.dp).clip(RoundedCornerShape(12.dp)).background(c))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Box(Modifier.fillMaxWidth(0.85f).height(14.dp).clip(RoundedCornerShape(4.dp)).background(c))
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(0.6f).height(10.dp).clip(RoundedCornerShape(4.dp)).background(c))
                    Spacer(Modifier.height(10.dp))
                    Box(Modifier.width(90.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(c))
                }
            }
        }
    }
}

@Composable
fun EmptyState(emoji: String, title: String, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(96.dp).clip(RoundedCornerShape(48.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) { Text(emoji, fontSize = 44.sp) }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun InfoTile(label: String, value: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
        modifier = modifier,
    )
}

/** Mřížka dlaždic (ikona + krátký popis) – vejde se celá na displej, bez posouvání do strany. */
@Composable
fun <T> TileGrid(
    items: List<T>,
    columns: Int,
    selected: (T) -> Boolean,
    emoji: (T) -> String,
    label: (T) -> String,
    modifier: Modifier = Modifier,
    onClick: (T) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.chunked(columns).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { t ->
                    val on = selected(t)
                    Surface(
                        onClick = { onClick(t) },
                        shape = RoundedCornerShape(14.dp),
                        color = if (on) cs.primary else cs.surfaceContainerHigh,
                        contentColor = if (on) cs.onPrimary else cs.onSurface,
                        modifier = Modifier.weight(1f).height(58.dp).focusRing(RoundedCornerShape(14.dp)),
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                            modifier = Modifier.padding(horizontal = 2.dp),
                        ) {
                            Text(emoji(t), fontSize = 19.sp)
                            Text(
                                label(t),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** Kompaktní rozbalovací tlačítko (pilulka) s nabídkou. */
@Composable
fun DropChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    menu: @Composable ColumnScope.(close: () -> Unit) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(50),
            color = if (active) cs.primaryContainer else cs.surfaceContainerHigh,
            contentColor = if (active) cs.onPrimaryContainer else cs.onSurface,
            modifier = Modifier.fillMaxWidth().height(38.dp).focusRing(RoundedCornerShape(50)),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.padding(start = 10.dp, end = 4.dp),
            ) {
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(Icons.Filled.ArrowDropDown, null, Modifier.size(20.dp))
            }
        }
        DropdownMenu(modifier = Modifier.tvFocusFrame(), expanded = open, onDismissRequest = { open = false }) {
            menu { open = false }
        }
    }
}


/** Výrazný rámeček kolem prvku, na kterém je výběr dálkového ovladače (TV). */
fun Modifier.focusRing(shape: androidx.compose.ui.graphics.Shape): Modifier = composed {
    var focused by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val tv = remember { isTvDevice(ctx) } // na televizi kreslí rámeček tvFocusFrame()
    // Kontrastní rámeček (světlý v tmavém motivu, tmavý ve světlém) je vidět i na vybrané dlaždici
    // s barevným pozadím; zvýrazněný prvek se navíc mírně zvětší.
    this.onFocusChanged { focused = it.hasFocus }
        .graphicsLayer {
            val sc = if (focused) 1.04f else 1f
            scaleX = sc
            scaleY = sc
        }
        .then(
            if (focused && !tv) Modifier.border(3.dp, cs.inverseSurface, shape).padding(1.5.dp).border(2.dp, cs.primary, shape)
            else Modifier
        )
}

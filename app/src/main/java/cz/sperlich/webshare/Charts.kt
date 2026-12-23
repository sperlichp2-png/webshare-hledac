@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package cz.sperlich.webshare

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage

fun ratingColor(r: Double): Color = when {
    r >= 7.5 -> Color(0xFF2E7D32)
    r >= 6.0 -> Color(0xFFF9A825)
    r > 0 -> Color(0xFFC62828)
    else -> Color(0xFF757575)
}

@Composable
fun ChartsScreen(vm: MainViewModel, onOpen: (TmdbItem) -> Unit) {
    if (vm.tmdbKey.isBlank()) {
        TmdbKeySetup(vm)
        return
    }
    val cs = MaterialTheme.colorScheme
    val grid = rememberLazyGridState()
    LaunchedEffect(Unit) { if (vm.chartItems.isEmpty()) vm.loadChart(true) }
    val nearEnd by remember {
        derivedStateOf {
            val info = grid.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 9
        }
    }
    val visible = vm.chartVisible()
    val checking = vm.chartChecking()
    LaunchedEffect(nearEnd, visible.size, checking) {
        // Dotahovat další stránky, když je dole málo dostupných filmů (a dokončila se kontrola).
        if (checking == 0 && (nearEnd || (visible.size < 12 && vm.chartPage < 6))) vm.loadChart(false)
    }

    // Záhlaví je součástí mřížky – při posouvání odjede a plakáty mají celý displej.
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 108.dp),
        state = grid,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(
                Modifier.fillMaxWidth()
                    .background(
                        Brush.verticalGradient(listOf(cs.primaryContainer.copy(alpha = 0.6f), cs.background)),
                        RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp),
                    )
                    .padding(top = 12.dp, bottom = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Žebříčky", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    val kinds = listOf("movie" to "🎬 Filmy", "tv" to "📺 Seriály")
                    SingleChoiceSegmentedButtonRow(Modifier.width(220.dp)) {
                        kinds.forEachIndexed { i, (k, label) ->
                            SegmentedButton(
                                selected = vm.chartKind == k,
                                onClick = { vm.selectChartKind(k) },
                                shape = SegmentedButtonDefaults.itemShape(index = i, count = kinds.size),
                                icon = {},
                            ) { Text(label, maxLines = 1) }
                        }
                    }
                }
                val charts = vm.charts()
                TileGrid(
                    items = charts,
                    columns = if (charts.size > 8) 5 else 4,
                    selected = { it.id == vm.chart },
                    emoji = { it.emoji },
                    label = { it.label },
                    onClick = { vm.selectChart(it.id) },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val sorts = listOf("rank" to "Pořadí", "rating" to "Hodnocení ★", "new" to "Nejnovější", "name" to "Název")
                    DropChip(
                        "↕ " + (sorts.firstOrNull { it.first == vm.chartSort }?.second ?: "Pořadí"),
                        active = vm.chartSort != "rank",
                        modifier = Modifier.weight(1f),
                    ) { close ->
                        sorts.forEach { (k, label) ->
                            DropdownMenuItem(
                                text = { Text(label) },
                                onClick = { close(); vm.chartSort = k },
                            )
                        }
                    }
                    val mins = listOf(0 to "Vše", 6 to "★ 6+", 7 to "★ 7+", 8 to "★ 8+")
                    DropChip(
                        if (vm.chartMinRating == 0) "★ Hodnocení" else "★ ${vm.chartMinRating}+",
                        active = vm.chartMinRating > 0,
                        modifier = Modifier.weight(1f),
                    ) { close ->
                        mins.forEach { (k, label) ->
                            DropdownMenuItem(text = { Text(label) }, onClick = { close(); vm.chartMinRating = k })
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = vm.onlyAvailable,
                        onClick = { vm.setOnlyAvail(!vm.onlyAvailable) },
                        label = { Text(if (vm.onlyAvailable) "✔ Jen dostupné na Webshare" else "Jen dostupné na Webshare") },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.focusRing(RoundedCornerShape(50)),
                    )
                    if (checking > 0) {
                        Spacer(Modifier.width(10.dp))
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(6.dp))
                        Text("ověřuji $checking…", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                }
                if (vm.chart == "genre") {
                    androidx.compose.foundation.lazy.LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        items(vm.genres().size) { i ->
                            val (id, name) = vm.genres()[i]
                            FilterChip(
                                selected = vm.genre == id,
                                onClick = { vm.selectGenre(id) },
                                label = { Text(name) },
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.focusRing(RoundedCornerShape(50)),
                            )
                        }
                    }
                }
            }
        }
        itemsIndexed(visible, key = { _, it -> it.type + it.id }) { i, item ->
            PosterCard(item, rank = i + 1, versions = vm.chartAvail[item.type + item.id] ?: -1) { onOpen(item) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Box(Modifier.fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                when {
                    vm.chartLoading -> CircularProgressIndicator()
                    vm.chartError != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(vm.chartError ?: "", color = cs.error, textAlign = TextAlign.Center)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = { vm.loadChart(vm.chartItems.isEmpty()) }) { Text("Zkusit znovu") }
                            OutlinedButton(onClick = { vm.saveTmdbKey("") }) { Text("Změnit klíč") }
                        }
                    }
                    visible.isEmpty() && checking > 0 -> Text("Ověřuji, co je na Webshare…", color = cs.onSurfaceVariant)
                    visible.isEmpty() -> EmptyState("🎞️", "Nic dostupného", "Zkus jiný seznam nebo vypni „Jen dostupné na Webshare“.")
                }
            }
        }
    }
}

@Composable
fun PosterCard(item: TmdbItem, rank: Int, versions: Int = -1, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.focusRing(RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))
                .background(Brush.linearGradient(listOf(cs.primaryContainer, cs.tertiaryContainer))),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (item.type == "tv") "📺" else "🎬", fontSize = 34.sp)
            if (item.poster.isNotEmpty()) {
                AsyncImage(
                    model = item.poster, contentDescription = item.title,
                    contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
                )
            }
            if (item.type != "tv" && Watched.hasMovie(androidx.compose.ui.platform.LocalContext.current, listOf(item.title, item.original), item.year)) {
                WatchedBadge(Modifier.align(Alignment.TopEnd))
            }
            Text(
                "$rank",
                color = Color.White, fontWeight = FontWeight.Black, fontSize = 13.sp,
                modifier = Modifier.align(Alignment.TopStart).padding(5.dp)
                    .background(Color.Black.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
            if (versions > 0) {
                Text(
                    "▶ $versions",
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                        .background(Color(0xCC1B5FBF), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            } else if (versions == 0) {
                Text(
                    "není",
                    color = Color.White, fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.BottomStart).padding(5.dp)
                        .background(Color(0xCC616161), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
            if (item.rating > 0) {
                Text(
                    "★ %.1f".format(item.rating),
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(5.dp)
                        .background(ratingColor(item.rating), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            item.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 2.dp),
        )
        if (item.year.isNotEmpty()) {
            Text(
                item.year, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 2.dp),
            )
        }
    }
}

@Composable
fun TmdbKeySetup(vm: MainViewModel) {
    val ctx = LocalContext.current
    var key by remember { mutableStateOf("") }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            EmptyState(
                "🏆", "Žebříčky filmů a seriálů",
                "Data, plakáty a hodnocení bere appka z The Movie Database (TMDB), stejně jako tvůj Kodi doplněk. " +
                    "Vlož jednou stejný API klíč a appka si ho uloží šifrovaně v telefonu.",
            )
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = MaterialTheme.shapes.large,
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Kde klíč najdeš", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "• v Kodi: Doplňky → Webshare hledání → Nastavení → „TMDB: API klíč“\n" +
                            "• na themoviedb.org: přihlásit se → Nastavení → API → „Klíč API“ (nebo „Read Access Token“)",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    TvOutlinedTextField(
                        value = key, onValueChange = { key = it },
                        label = { Text("TMDB API klíč") }, singleLine = true,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = { vm.saveTmdbKey(key) },
                        enabled = key.trim().length >= 20,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Uložit a načíst žebříčky") }
                    TextButton(
                        onClick = {
                            try {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.themoviedb.org/settings/api")))
                            } catch (e: Exception) {
                                // bez prohlížeče
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Otevřít themoviedb.org") }
                }
            }
        }
    }
}

@Composable
fun ChartDetailSheet(vm: MainViewModel, item: TmdbItem, onFind: (VersionsRequest) -> Unit, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val series = item.type == "tv"
    ModalBottomSheet(
        modifier = Modifier.tvFocusFrame(),
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = cs.surfaceContainerLow,
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (item.backdrop.isNotEmpty()) {
                AsyncImage(
                    model = item.backdrop, contentDescription = null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)),
                )
            }
            Row(verticalAlignment = Alignment.Top) {
                if (item.poster.isNotEmpty()) {
                    AsyncImage(
                        model = item.poster, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(92.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)),
                    )
                    Spacer(Modifier.width(14.dp))
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(item.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    if (item.original.isNotEmpty() && item.original != item.title) {
                        Text(item.original, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                    }
                    Text(
                        listOf(if (series) "Seriál" else "Film", item.year).filter { it.isNotEmpty() }.joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    )
                    if (item.rating > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Tag("★ %.1f".format(item.rating), ratingColor(item.rating))
                            Spacer(Modifier.width(6.dp))
                            Text("${item.votes} hodnocení", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
            if (item.genres.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    item.genres.forEach { Tag(it, cs.secondary) }
                }
            }
            Text(
                item.overview.ifEmpty { "Český popis zatím není k dispozici." },
                style = MaterialTheme.typography.bodyMedium,
            )
            Spacer(Modifier.height(4.dp))
            FavTitleButton(
                FavTitle(
                    series = series, title = item.title, query = item.title, tmdbId = item.id,
                    poster = item.poster, year = if (series) "" else item.year, original = item.original,
                ),
                Modifier.fillMaxWidth(),
            )
            val shown = item.title + if (item.year.isNotEmpty() && !series) " (${item.year})" else ""
            Button(
                onClick = {
                    onClose()
                    onFind(VersionsRequest(shown, null, item.title, series, tmdbId = item.id, titles = listOf(item.title, item.original), year = item.year))
                },
                modifier = Modifier.fillMaxWidth().height(54.dp),
                shape = MaterialTheme.shapes.medium,
            ) { Text("🔎  Najít na Webshare", style = MaterialTheme.typography.titleMedium) }
            if (item.original.isNotEmpty() && item.original != item.title) {
                FilledTonalButton(
                    onClick = {
                        onClose()
                        onFind(VersionsRequest(item.original, null, item.original, series, tmdbId = item.id, titles = listOf(item.title, item.original), year = item.year))
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Hledat jako „${item.original}“", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            TextButton(
                onClick = {
                    onClose()
                    vm.searchFor(item.title, series)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Zobrazit všechny výsledky v Hledání") }
            Text(
                "Údaje a plakáty: The Movie Database (TMDB)",
                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
            )
        }
    }
}

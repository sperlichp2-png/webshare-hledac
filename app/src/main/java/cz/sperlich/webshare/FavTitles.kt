package cz.sperlich.webshare

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import org.json.JSONArray
import org.json.JSONObject

/** Oblíbený celý film nebo seriál (ne konkrétní soubor). */
data class FavTitle(
    val series: Boolean,
    val title: String,
    val query: String,
    val tmdbId: Int? = null,
    val poster: String = "",
    val year: String = "",
    val original: String = "",
    val adult: Boolean = false,
) {
    val key get() = (if (series) "tv:" else "movie:") + (tmdbId?.toString() ?: (normTitle(title) + "|" + year))
}

object FavTitles {
    private const val KEY = "tituly"
    private val version = mutableIntStateOf(0) // po změně překreslí obrazovky

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("oblibene_tituly", Context.MODE_PRIVATE)

    fun list(ctx: Context): List<FavTitle> {
        version.intValue
        return read(ctx)
    }

    fun read(ctx: Context): List<FavTitle> {
        val arr = try {
            JSONArray(prefs(ctx).getString(KEY, "[]") ?: "[]")
        } catch (e: Exception) {
            JSONArray()
        }
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { of(it) } }
    }

    fun of(o: JSONObject) = FavTitle(
        o.optBoolean("series"), o.optString("title"), o.optString("query"),
        o.optInt("tmdb", 0).takeIf { it > 0 }, o.optString("poster"), o.optString("year"),
        o.optString("original"), o.optBoolean("adult"),
    )

    fun json(t: FavTitle): JSONObject = JSONObject().put("series", t.series).put("title", t.title).put("query", t.query)
        .put("tmdb", t.tmdbId ?: 0).put("poster", t.poster).put("year", t.year)
        .put("original", t.original).put("adult", t.adult)

    fun has(ctx: Context, t: FavTitle) = list(ctx).any { it.key == t.key }

    fun toggle(ctx: Context, t: FavTitle) {
        val old = read(ctx)
        save(ctx, if (old.any { it.key == t.key }) old.filter { it.key != t.key } else listOf(t) + old)
    }

    /** Volá i synchronizace z pozadí – překreslení se proto řeší na hlavním vlákně. */
    fun save(ctx: Context, list: List<FavTitle>) {
        val arr = JSONArray()
        list.forEach { arr.put(json(it)) }
        prefs(ctx).edit().putString(KEY, arr.toString()).apply()
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }
}

@Composable
fun FavTitleButton(t: FavTitle, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val on = FavTitles.has(ctx, t)
    val what = if (t.series) "seriál" else "film"
    OutlinedButton(onClick = { FavTitles.toggle(ctx, t) }, modifier = modifier.focusRing(RoundedCornerShape(50))) {
        Text(if (on) "❤️ V oblíbených" else "🤍 Celý $what do oblíbených", color = MaterialTheme.colorScheme.primary)
    }
}

/** Řada plakátů v Oblíbených. */
@Composable
fun FavTitlesRow(titles: List<FavTitle>, onOpen: (FavTitle) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Filmy a seriály", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(titles, key = { it.key }) { t ->
                Column(
                    Modifier.width(112.dp).focusRing(RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp))
                        .clickable { onOpen(t) },
                ) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))
                            .background(cs.surfaceContainerHighest),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (t.series) "📺" else "🎬", fontSize = 34.sp)
                        if (t.poster.isNotEmpty()) {
                            AsyncImage(
                                model = t.poster, contentDescription = t.title,
                                contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize(),
                            )
                        }
                    }
                    Text(
                        t.title, style = MaterialTheme.typography.labelLarge, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(4.dp),
                    )
                }
            }
        }
    }
}

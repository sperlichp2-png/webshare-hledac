package cz.sperlich.webshare

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding

/** Zhlédnuté filmy a díly (jen v tomto zařízení). Platí pro všechny verze téhož filmu nebo dílu. */
object Watched {
    private const val PREFS = "videne"
    private const val KEY = "klice"
    private val version = mutableIntStateOf(0) // po změně překreslí obrazovky
    private val GROUP_PREFIX = Regex("^\\s*[\\[(][^\\])]*[\\])]\\s*")
    private val NON_WORD = Regex("[\\W_]+")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun all(ctx: Context): Set<String> {
        version.intValue // čtení stavu kvůli Compose
        return prefs(ctx).getStringSet(KEY, emptySet()) ?: emptySet()
    }

    private fun norm(s: String) = NameParser.stripDiacritics(s).lowercase().replace(NON_WORD, " ").trim()

    private fun keys(ident: String, name: String): List<String> {
        val out = mutableListOf("f:$ident")
        val clean = name.replace(GROUP_PREFIX, "")
        val title = norm(NameParser.cleanTitle(clean))
        val ep = NameParser.episode(clean)
        val year = NameParser.year(clean)
        if (ep != null) out.add("e:$title|${ep.first}|${ep.second}")
        else if (year != null) out.add("m:$title|$year")
        return out
    }

    fun raw(ctx: Context): Set<String> = prefs(ctx).getStringSet(KEY, emptySet())?.toSet() ?: emptySet()

    fun replace(ctx: Context, set: Set<String>) = save(ctx, set)

    private fun save(ctx: Context, set: Set<String>) {
        prefs(ctx).edit().putStringSet(KEY, set.toSet()).apply()
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }

    fun mark(ctx: Context, ident: String, name: String) {
        if (ident.isEmpty() || NameParser.looksAdult(name)) return
        val old = all(ctx)
        val k = keys(ident, name)
        if (!old.containsAll(k)) save(ctx, old + k)
    }

    fun has(ctx: Context, files: List<Item>): Boolean {
        val set = all(ctx)
        return set.isNotEmpty() && files.any { i -> keys(i.f.ident, i.f.name).any { it in set } }
    }

    /** Film ze žebříčku (český nebo původní název + rok, tolerance roku ±1). */
    fun hasMovie(ctx: Context, titles: List<String>, year: String): Boolean {
        val set = all(ctx)
        val y = year.toIntOrNull() ?: return false
        return titles.any { t -> (y - 1..y + 1).any { "m:${norm(t)}|$it" in set } }
    }

    fun set(ctx: Context, files: List<Item>, watched: Boolean) {
        val k = files.flatMap { keys(it.f.ident, it.f.name) }.toSet()
        save(ctx, if (watched) all(ctx) + k else all(ctx) - k)
    }

    fun clear(ctx: Context) = save(ctx, emptySet())
}

@Composable
fun WatchedBadge(modifier: Modifier = Modifier) {
    Text(
        "✓ Viděno", color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.padding(4.dp).background(Color(0xFF2E7D32), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    )
}

@Composable
fun WatchedToggle(files: List<Item>, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    if (files.isEmpty() || files.any { it.f.adult || NameParser.looksAdult(it.f.name) }) return
    val seen = Watched.has(ctx, files)
    OutlinedButton(
        onClick = { Watched.set(ctx, files, !seen) },
        modifier = modifier.focusRing(RoundedCornerShape(50)),
    ) {
        Text(if (seen) "↺ Zrušit „viděno“" else "✓ Označit jako viděné", color = MaterialTheme.colorScheme.primary)
    }
}

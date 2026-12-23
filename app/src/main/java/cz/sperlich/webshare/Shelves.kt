package cz.sperlich.webshare

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/** Jedna řada na domovské obrazovce. Načte se, až když se k ní doroluje. */
class Shelf(val id: String, val title: String, val load: (Tmdb) -> List<TmdbItem>) {
    val items = mutableStateListOf<TmdbItem>()
    /** 0 nenačteno, 1 načítá se, 2 hotovo, 3 výpadek */
    var state by mutableStateOf(0)
}

object Shelves {
    /** Titul, podle kterého se doporučuje. */
    data class Seed(val type: String, val id: Int, val title: String)

    private fun discover(kind: String, vararg p: Pair<String, String>): (Tmdb) -> List<TmdbItem> =
        { t -> t.page("discover/$kind", mapOf("sort_by" to "popularity.desc") + p, 1, kind).first }

    /** Žánry od nejčastějšího. Každý titul rozdá svým žánrům body, novější zhlédnutí víc. */
    fun taste(genres: List<List<Int>>): List<Int> {
        val points = LinkedHashMap<Int, Int>()
        genres.forEachIndexed { i, g -> g.forEach { points[it] = (points[it] ?: 0) + (genres.size - i + 2) } }
        return points.entries.sortedByDescending { it.value }.map { it.key }
    }

    /** Řady pod sebou: nejdřív doporučení podle sledovaného, pak oblíbené žánry a stálé nabídky. */
    fun build(seeds: List<Seed>, movieTaste: List<Int>, tvTaste: List<Int>, month: Int): List<Shelf> {
        val out = ArrayList<Shelf>()
        seeds.distinctBy { it.type + it.id }.take(3).forEach { s ->
            out += Shelf("dop:${s.type}${s.id}", "Líbilo se ti ${s.title}?") { t -> t.page("${s.type}/${s.id}/recommendations", emptyMap(), 1, s.type).first }
        }
        val movies = (movieTaste + listOf(35, 12, 80, 878)).distinct().filter { g -> Tmdb.MOVIE_GENRES.any { it.first == g } }
        val shows = (tvTaste + listOf(80, 35)).distinct().filter { g -> Tmdb.TV_GENRES.any { it.first == g } }
        fun movie(g: Int, mine: Boolean) = Tmdb.MOVIE_GENRES.first { it.first == g }.second.let { n ->
            Shelf("film:$g", if (mine) "Tvůj žánr: $n" else "Filmy: $n", discover("movie", "with_genres" to "$g", "vote_average.gte" to "6.3", "vote_count.gte" to "200"))
        }
        fun show(g: Int, mine: Boolean) = Tmdb.TV_GENRES.first { it.first == g }.second.let { n ->
            Shelf("serial:$g", if (mine) "Seriály pro tebe: $n" else "Seriály: $n", discover("tv", "with_genres" to "$g", "vote_average.gte" to "7", "vote_count.gte" to "80"))
        }
        val myM = movies.filter { it in movieTaste }.take(2)
        val myS = shows.filter { it in tvTaste }.take(2)
        myM.forEach { out += movie(it, true) }
        myS.forEach { out += show(it, true) }
        if (month == 12 || month == 1) out += Shelf("vanoce", "Vánoční filmy") { t -> t.chart("movie", "xmas", 0, 1).first }
        out += Shelf("novinky", "Filmové novinky") { t -> t.chart("movie", "news", 0, 1).first }
        out += Shelf("cz", "České a slovenské filmy", discover("movie", "with_origin_country" to "CZ|SK", "vote_count.gte" to "10"))
        out += Shelf("pohadky", "Pohádky") { t -> t.chart("movie", "pohadky", 0, 1).first }
        out += Shelf("nej_filmy", "Nejlépe hodnocené filmy") { t -> t.chart("movie", "top", 0, 1).first }
        out += Shelf("nej_serialy", "Nejlépe hodnocené seriály") { t -> t.chart("tv", "top", 0, 1).first }
        movies.filter { it !in myM }.take(4).forEach { out += movie(it, false) }
        shows.filter { it !in myS }.take(2).forEach { out += show(it, false) }
        out += Shelf("cz_serialy", "České a slovenské seriály", discover("tv", "with_origin_country" to "CZ|SK"))
        return out
    }

    private fun prefs(ctx: Context) = Profile.store(ctx, "rady")
    fun hidden(ctx: Context): Set<String> = prefs(ctx).getStringSet("skryte", emptySet())?.toSet() ?: emptySet()
    fun setHidden(ctx: Context, s: Set<String>) = prefs(ctx).edit().putStringSet("skryte", s).apply()
}

/** Které řady se mají na domovské obrazovce ukazovat. */
@Composable
fun ShelvesDialog(vm: MainViewModel, onClose: () -> Unit) {
    val ctx = LocalContext.current
    var hidden by remember { mutableStateOf(Shelves.hidden(ctx)) }
    // Doporučení podle jednotlivých titulů se zapínají jedním přepínačem.
    val rows = listOf("dop" to "Doporučení podle sledovaného") + vm.shelves.filter { !it.id.startsWith("dop:") }.map { it.id to it.title }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose,
        title = { Text("Řady na domovské obrazovce") },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                items(rows, key = { it.first }) { (id, name) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { hidden = if (id in hidden) hidden - id else hidden + id; Shelves.setHidden(ctx, hidden); vm.hiddenShelves = hidden }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = id !in hidden, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                        Text(name)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Hotovo") } },
    )
}

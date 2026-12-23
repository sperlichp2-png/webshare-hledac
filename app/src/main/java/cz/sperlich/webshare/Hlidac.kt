package cz.sperlich.webshare

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Co se objevilo na Webshare. */
data class News(val title: FavTitle, val text: String, val time: Long)

/** Hlídá tituly, které na Webshare chybí, a nové díly oblíbených seriálů. */
object Hlidac {
    private val version = mutableIntStateOf(0)
    private fun prefs(ctx: Context) = Profile.store(ctx, "hlidani")
    private fun changed() = android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }

    private fun arr(ctx: Context, key: String) = try { JSONArray(prefs(ctx).getString(key, "[]")) } catch (e: Exception) { JSONArray() }

    fun read(ctx: Context): List<FavTitle> = arr(ctx, "tituly").let { a -> List(a.length()) { FavTitles.of(a.getJSONObject(it)) } }
    fun list(ctx: Context): List<FavTitle> { version.intValue; return read(ctx) }

    fun save(ctx: Context, l: List<FavTitle>) {
        prefs(ctx).edit().putString("tituly", JSONArray(l.distinctBy { it.key }.map { FavTitles.json(it) }).toString()).apply()
        changed()
    }

    fun toggle(ctx: Context, t: FavTitle) = read(ctx).let { old -> save(ctx, if (old.any { it.key == t.key }) old.filter { it.key != t.key } else listOf(t) + old) }

    fun news(ctx: Context): List<News> {
        version.intValue
        return arr(ctx, "novinky").let { a -> List(a.length()) { a.getJSONObject(it).let { o -> News(FavTitles.of(o.getJSONObject("titul")), o.optString("text"), o.optLong("t")) } } }
    }

    private fun saveNews(ctx: Context, l: List<News>) {
        val a = JSONArray(l.distinctBy { it.title.key }.take(20).map { JSONObject().put("titul", FavTitles.json(it.title)).put("text", it.text).put("t", it.time) })
        prefs(ctx).edit().putString("novinky", a.toString()).apply()
        changed()
    }

    fun seen(ctx: Context, t: FavTitle) = saveNews(ctx, news(ctx).filter { it.title.key != t.key })

    fun episodes(ctx: Context) = prefs(ctx).getBoolean("nove_dily", true)
    fun setEpisodes(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("nove_dily", on).apply()

    // ---------- hledání ----------
    fun names(t: FavTitle, tmdb: Tmdb?): List<String> {
        val more = if (t.series && t.tmdbId != null && tmdb != null) try { tmdb.tvInfo(t.tmdbId).titles.take(2) } catch (e: TmdbException) { emptyList() } else emptyList()
        return (more + listOf(t.title, t.query, t.original)).filter { it.isNotBlank() }.distinctBy { normTitle(it) }.take(3)
    }

    fun isThere(search: (String, Int, Int) -> SearchResult, t: FavTitle, names: List<String>): Boolean =
        if (t.series) SeriesFinder.showFiles(search, names) > 0 else SeriesFinder.movieFiles(search, names, t.year, deep = false).isNotEmpty()

    /** Soubory nejnovějšího dílu, který je na Webshare v sériích from a dalších. */
    fun newest(search: (String, Int, Int) -> SearchResult, names: List<String>, seasons: List<Int>): List<Item> {
        for (s in seasons.distinct().sortedDescending()) {
            val found = names.take(2).flatMap { n ->
                val q = NameParser.stripDiacritics("$n S%02d".format(s))
                val out = ArrayList<WsFile>()
                for (offset in listOf(0, 100, 200)) {
                    val r = search(q, 100, offset)
                    out += r.files
                    if (SeriesFinder.exhausted(q, r, offset + 100)) break
                }
                out
            }.distinctBy { it.ident }.filter { SeriesFinder.matches(it.name, names) }.map { Item.of(it) }
                .filter { it.isVideo && it.episode?.first == s && !NameParser.isTrailer(it.f.name, it.f.size) }
            val top = found.maxOfOrNull { it.episode!!.second } ?: continue
            return found.filter { it.episode!!.second == top }
        }
        return emptyList()
    }

    private fun num(e: Pair<Int, Int>) = e.first * 1000 + e.second

    fun langNote(files: List<Item>) = when {
        files.any { it.lang == "CZ" } -> "česky"
        files.any { it.lang == "SK" } -> "slovensky"
        files.any { it.lang == "CZ tit" } -> "s českými titulky"
        else -> "zatím bez češtiny"
    }

    /** Jedna kontrola zapnutého nebo daného profilu. Blokující. Vrací nové věci. */
    fun check(ctx: Context, search: (String, Int, Int) -> SearchResult, tmdb: Tmdb?): List<News> {
        val fresh = ArrayList<News>()
        val now = System.currentTimeMillis()
        val done = HashSet<String>()
        for (t in read(ctx).take(40)) if (isThere(search, t, names(t, tmdb))) {
            done += t.key
            fresh += News(t, "Je na Webshare", now)
            t.tmdbId?.let { ctx.getSharedPreferences("dostupnost", Context.MODE_PRIVATE).edit().putString((if (t.series) "tv" else "movie") + it, "1:$now").apply() }
        }
        if (episodes(ctx)) for (t in FavTitles.read(ctx).filter { it.series && !it.adult }.take(40)) {
            val key = "dil_" + t.key
            val names = names(t, tmdb)
            val known = prefs(ctx).getInt(key, -1)
            val seasons = if (known >= 1000) listOf(known / 1000, known / 1000 + 1)
            else try { t.tmdbId?.let { tmdb?.tvInfo(it)?.seasons?.sortedDescending()?.take(3) } } catch (e: TmdbException) { null }?.ifEmpty { null } ?: listOf(1, 2, 3)
            val files = newest(search, names, seasons)
            val e = files.firstOrNull()?.episode ?: continue
            if (num(e) <= known) continue
            prefs(ctx).edit().putInt(key, num(e)).apply()
            // Poprvé se jen zapamatuje, co už na Webshare je.
            if (known >= 0) fresh += News(t, "${e.first}. série, ${e.second}. díl, ${langNote(files)}", now)
        }
        if (done.isNotEmpty()) save(ctx, read(ctx).filter { it.key !in done })
        if (fresh.isNotEmpty()) saveNews(ctx, fresh + news(ctx))
        return fresh
    }

    /** Zkontroluje všechny profily. Výjimka = výpadek, zkusit později. */
    fun checkAll(ctx: Context): List<News> {
        val st = Storage(ctx)
        val api = WebshareApi(st.token, st.deviceUuid)
        val tmdb = st.tmdbKey.takeIf { it.isNotBlank() }?.let { Tmdb.cacheDir = Tmdb.cacheDir ?: ctx.cacheDir; Tmdb(it) }
        return Profile.entries.flatMap { p -> check(Profile.fix(ctx, p), { q, n, o -> Thread.sleep(150); api.search(q, "video", "", n, o) }, tmdb) }
    }

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<HlidacWorker>(6, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(ctx).enqueueUniquePeriodicWork("hlidani-titulu", ExistingPeriodicWorkPolicy.KEEP, req)
    }

    /** Upozornění jen v telefonu; televize novinky ukáže na domovské obrazovce. */
    fun notify(ctx: Context, fresh: List<News>) {
        if (fresh.isEmpty() || isTvDevice(ctx)) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("hlidani", "Nové na Webshare", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 7, Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_NEWS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val lines = fresh.joinToString("\n") { "${it.title.title}: ${it.text.replaceFirstChar { c -> c.lowercase() }}" }
        nm.notify(
            4712, NotificationCompat.Builder(ctx, "hlidani").setSmallIcon(android.R.drawable.stat_notify_more)
                .setContentTitle(if (fresh.size == 1) fresh[0].title.title else "Nové na Webshare (${fresh.size})")
                .setContentText(if (fresh.size == 1) fresh[0].text else lines.replace("\n", ", "))
                .setStyle(NotificationCompat.BigTextStyle().bigText(if (fresh.size == 1) fresh[0].text else lines))
                .setContentIntent(open).setAutoCancel(true).build()
        )
    }
}

class HlidacWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (Storage(applicationContext).token.isEmpty()) return@withContext Result.success()
        try {
            Hlidac.notify(applicationContext, Hlidac.checkAll(applicationContext))
            Result.success()
        } catch (e: Exception) {
            if (runAttemptCount < 3) Result.retry() else Result.success()
        }
    }
}

fun TmdbItem.asFav() = FavTitle(type == "tv", title, title, id, poster, year, original)

/** „Pohlídat“ u titulu, který na Webshare není. Poprvé si v telefonu řekne o povolení upozornění. */
@Composable
fun WatchForButton(t: FavTitle, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val on = Hlidac.list(ctx).any { it.key == t.key }
    val ask = rememberNotifyAsk()
    PlainButton(if (on) "Hlídám, ozvu se" else "Pohlídat", modifier) {
        if (!on) ask()
        Hlidac.toggle(ctx, t)
        Toast.makeText(ctx, if (on) "Už nehlídám" else "Až se „${t.title}“ objeví na Webshare, dám vědět", Toast.LENGTH_SHORT).show()
    }
}

@Composable
private fun rememberNotifyAsk(): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    return { if (android.os.Build.VERSION.SDK_INT >= 33 && !isTvDevice(ctx)) launcher.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
}

/** Seznam hlídaných titulů (Moje → Hlídané). */
@Composable
fun HlidaneScreen(vm: MainViewModel, onTitle: (FavTitle) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val list = Hlidac.list(ctx)
    var add by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var eps by remember { mutableStateOf(Hlidac.episodes(ctx)) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Chybí ti něco na Webshare? Přidej to sem a dám vědět, až se to objeví.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    AmberButton("Přidat titul", false, icon = false) { add = true }
                    PlainButton(if (busy) "Kontroluji…" else "Zkontrolovat teď") {
                        if (!busy) scope.launch {
                            busy = true
                            val r = withContext(Dispatchers.IO) { try { Hlidac.checkAll(ctx.applicationContext) } catch (e: WebshareException) { null } }
                            busy = false
                            Toast.makeText(ctx, if (r == null) "Webshare teď neodpovídá, zkus to později." else if (r.isEmpty()) "Zatím nic nového" else "Nové: " + r.joinToString { it.title.title }, Toast.LENGTH_LONG).show()
                        }
                    }
                }
                SettingSwitch("Nové díly oblíbených seriálů", "Kontroluje se samo několikrát denně", eps) { eps = it; Hlidac.setEpisodes(ctx, it) }
            }
        }
        if (list.isEmpty()) item { EmptyState("🔔", "Zatím nic nehlídám", "Přidej film nebo seriál, který na Webshare chybí.") }
        items(list, key = { it.key }) { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(onClick = { onTitle(t) }, shape = RoundedCornerShape(12.dp), color = cs.surfaceContainerLow, modifier = Modifier.weight(1f)) {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                        Text(t.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOf(if (t.series) "Seriál" else "Film", t.year).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    }
                }
                IconButton(onClick = { Hlidac.toggle(ctx, t) }) { Icon(Icons.Filled.Close, "Přestat hlídat") }
            }
        }
    }
    if (add) AddWatchDialog(vm, "", onTitle) { add = false }
}

/** Vyhledá titul v TMDB. Když na Webshare je, rovnou ho otevře, jinak ho začne hlídat. */
@Composable
fun AddWatchDialog(vm: MainViewModel, start: String, onTitle: (FavTitle) -> Unit, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val ask = rememberNotifyAsk()
    var text by remember { mutableStateOf(start) }
    var asked by remember { mutableStateOf(start) }
    var found by remember { mutableStateOf<List<TmdbItem>?>(null) }
    var busy by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(asked) { found = null; if (asked.isNotBlank()) found = vm.findAny(asked) }
    AlertDialog(
        modifier = Modifier.tvFocusFrame(), onDismissRequest = onClose,
        title = { Text("Pohlídat titul") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TvOutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, label = { Text("Název filmu nebo seriálu") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { asked = text.trim() }),
                )
                if (text.trim() != asked) PlainButton("Najít", Modifier.fillMaxWidth()) { asked = text.trim() }
                if (vm.tmdbKey.isBlank()) Text("K vyhledání titulu je potřeba klíč TMDB (Účet, Žebříčky a plakáty).", color = cs.onSurfaceVariant)
                else if (asked.isNotBlank() && found == null) CircularProgressIndicator()
                else if (found?.isEmpty() == true) Text("Nic takového jsem nenašel.", color = cs.onSurfaceVariant)
                LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(found.orEmpty(), key = { it.type + it.id }) { i ->
                        val on = Hlidac.list(ctx).any { it.key == i.asFav().key }
                        Surface(
                            onClick = {
                                if (on) Hlidac.toggle(ctx, i.asFav())
                                else if (busy == null) scope.launch {
                                    busy = i.id
                                    val there = vm.isThere(i)
                                    busy = null
                                    if (there) { onClose(); onTitle(i.asFav()) } else {
                                        ask()
                                        Hlidac.toggle(ctx, i.asFav())
                                        Toast.makeText(ctx, "Na Webshare teď není. Až se objeví, dám vědět.", Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            shape = RoundedCornerShape(10.dp), color = if (on) cs.tertiaryContainer else cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(i.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(listOf(if (i.type == "tv") "Seriál" else "Film", i.year).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(if (busy == i.id) "Ověřuji…" else if (on) "Hlídám" else "Pohlídat", style = MaterialTheme.typography.labelLarge, color = cs.primary)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text("Hotovo") } },
    )
}

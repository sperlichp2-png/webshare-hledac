package cz.sperlich.webshare

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Cat(val label: String, val api: String, val video: Boolean, val emoji: String) {
    VIDEO("Video", "video", true, "▶️"),
    FILMY("Filmy", "video", true, "🎬"),
    SERIALY("Seriály", "video", true, "📺"),
    HUDBA("Hudba", "audio", false, "🎵"),
    OBRAZKY("Obrázky", "images", false, "🖼️"),
    ARCHIVY("Archivy", "archives", false, "🗜️"),
    DOKUMENTY("Dokumenty", "docs", false, "📄"),
    EROTIKA("Erotika", "adult", false, "🔞"),
    VSE("Vše", "", false, "🌐"),
}

enum class Sort(val label: String, val api: String) {
    REL("Nejlepší shoda", ""),
    RECENT("Nejnovější", "recent"),
    RATING("Hodnocení", "rating"),
    LARGE("Největší", "largest"),
    SMALL("Nejmenší", "smallest"),
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        const val PAGE = 50
    }

    val store = Storage(app)
    val api = WebshareApi(store.token, store.deviceUuid)

    // ---------- účet ----------
    var loggedIn by mutableStateOf(store.token.isNotEmpty())
        private set
    var user by mutableStateOf<UserInfo?>(null)
        private set
    var userError by mutableStateOf<String?>(null)
        private set
    var loginBusy by mutableStateOf(false)
        private set
    var loginError by mutableStateOf<String?>(null)
        private set

    // ---------- hledání ----------
    var query by mutableStateOf("")
    var searchedQuery by mutableStateOf("")
        private set
    var cat by mutableStateOf(Cat.VIDEO)
        private set
    var sort by mutableStateOf(Sort.REL)
        private set
    val qualities = mutableStateListOf<String>()
    val langs = mutableStateListOf<String>()
    val items = mutableStateListOf<Item>()
    var total by mutableIntStateOf(0)
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var endReached by mutableStateOf(false)
        private set

    // ---------- navigace a vzhled ----------
    var tab by mutableIntStateOf(0)
    var focusSearch by mutableStateOf(false)
    var voiceRequest by mutableIntStateOf(0)
    var voicePlay by mutableStateOf<String?>(null)
    var themeMode by mutableIntStateOf(store.themeMode)
        private set
    var dynamicColor by mutableStateOf(store.dynamicColor)
        private set

    fun setTheme(mode: Int) {
        themeMode = mode
        store.themeMode = mode
    }

    fun setDynamic(on: Boolean) {
        dynamicColor = on
        store.dynamicColor = on
    }

    /** Text sdílený z jiné aplikace (např. název filmu z ČSFD) → rovnou hledat. */
    fun searchShared(text: String) {
        val q = text.replace(Regex("https?://\\S+"), " ").lines()
            .map { it.trim() }.firstOrNull { it.isNotEmpty() }?.take(120) ?: return
        tab = 0
        search(q)
    }

    var showAdult by mutableStateOf(store.showAdult)
        private set

    fun categories(): List<Cat> = Cat.entries.filter { showAdult || it != Cat.EROTIKA }

    fun setAdultVisible(on: Boolean) {
        showAdult = on
        store.showAdult = on
        if (!on && cat == Cat.EROTIKA) selectCat(Cat.VIDEO)
    }

    /** Technické údaje souborů (jazyk zvuku, rozlišení) – pro nabídku verzí jako v Kodi. */
    val infoCache = mutableStateMapOf<String, FileInfo>()
    var grouped by mutableStateOf(true)

    /** Rozkoukané filmy a díly (Pokračovat v přehrávání). */
    val watching = mutableStateListOf<Watch>().apply { addAll(WatchStore.list(app)) }

    fun reloadWatching() {
        watching.clear()
        watching.addAll(WatchStore.list(getApplication()))
    }

    val history = mutableStateListOf<String>().apply { addAll(store.history()) }
    val favorites = mutableStateListOf<WsFile>().apply { addAll(store.favorites()) }

    private var offset = 0
    private var generation = 0
    private var job: Job? = null

    // ---------- přihlášení ----------
    fun login(username: String, password: String) {
        if (loginBusy) return
        val u = username.trim()
        viewModelScope.launch {
            loginBusy = true
            loginError = null
            try {
                val t = withContext(Dispatchers.IO) { api.login(u, password) }
                store.saveLogin(u, t)
                loggedIn = true
                refreshUser()
            } catch (e: WebshareException) {
                loginError = e.message
            } finally {
                loginBusy = false
            }
        }
    }

    fun logout() {
        store.clearLogin()
        api.token = ""
        user = null
        loggedIn = false
    }

    fun refreshUser() {
        viewModelScope.launch {
            try {
                user = withContext(Dispatchers.IO) { api.userData() }
                userError = null
            } catch (e: WebshareException) {
                userError = e.message
            }
        }
    }

    // ---------- hledání ----------
    fun search(q: String = query) {
        val text = q.trim()
        if (text.isEmpty()) return
        query = text
        searchedQuery = text
        // Hledání v Erotice a hledání pro dospělé se do historie neukládá.
        if (cat != Cat.EROTIKA && !NameParser.looksAdult(text)) {
            history.clear()
            history.addAll(store.addHistory(text))
        }
        restart()
    }

    fun selectCat(c: Cat) {
        if (c == cat) return
        val reload = c.api != cat.api
        cat = c
        if (searchedQuery.isEmpty()) return
        if (reload) restart() else fill()
    }

    fun selectSort(s: Sort) {
        if (s == sort) return
        sort = s
        if (searchedQuery.isNotEmpty()) restart()
    }

    fun toggleQuality(q: String) {
        if (q in qualities) qualities.remove(q) else qualities.add(q)
        fill()
    }

    fun toggleLang(l: String) {
        if (l in langs) langs.remove(l) else langs.add(l)
        fill()
    }

    fun clearSearch() {
        job?.cancel()
        generation++
        query = ""
        searchedQuery = ""
        items.clear()
        loading = false
        error = null
    }

    fun retry() {
        if (items.isEmpty()) restart() else loadMore()
    }

    private fun matches(it: Item): Boolean {
        if (!showAdult && cat != Cat.EROTIKA && NameParser.looksAdult(it.f.name)) return false
        if (cat.video) {
            if (!it.isVideo) return false
            if (cat == Cat.FILMY && it.isSeries) return false
            if (cat == Cat.SERIALY && !it.isSeries) return false
            if (qualities.isNotEmpty() && it.quality !in qualities) return false
            if (langs.isNotEmpty() && it.lang !in langs) return false
        }
        return true
    }

    fun visible(): List<Item> {
        val list = items.filter { matches(it) }
        return if (cat == Cat.SERIALY && sort == Sort.REL) {
            list.sortedWith(
                compareBy<Item>({ it.title.lowercase() }, { it.episode?.first ?: 0 }, { it.episode?.second ?: 0 })
            )
        } else list
    }

    private fun restart() {
        job?.cancel()
        generation++
        items.clear()
        offset = 0
        total = 0
        endReached = false
        error = null
        loading = false
        loadMore()
    }

    private fun fill() {
        if (searchedQuery.isNotEmpty() && visible().size < 15) loadMore()
    }

    fun loadMore() {
        if (loading || endReached || searchedQuery.isEmpty()) return
        val gen = generation
        val q = searchedQuery
        val c = cat.api
        val s = sort.api
        loading = true
        error = null
        job = viewModelScope.launch {
            try {
                val before = visible().size
                var pages = 0
                do {
                    val res = withContext(Dispatchers.IO) { api.search(q, c, s, PAGE, offset) }
                    if (gen != generation) return@launch
                    total = res.total
                    offset += PAGE
                    val known = items.mapTo(HashSet()) { it.f.ident }
                    items.addAll(res.files.filter { known.add(it.ident) }.map { Item.of(it) })
                    if (res.files.size < PAGE || offset >= res.total) endReached = true
                    pages++
                    // Při filtrech (Filmy, kvalita, jazyk) se dotahuje další stránka, dokud není co ukázat.
                } while (!endReached && visible().size - before < 15 && pages < 5)
            } catch (e: CancellationException) {
                throw e
            } catch (e: WebshareException) {
                if (gen == generation) error = e.message
            } finally {
                if (gen == generation) loading = false
            }
        }
    }

    // ---------- žebříčky (TMDB) ----------
    var tmdbKey by mutableStateOf(store.tmdbKey)
        private set
    private var tmdb = Tmdb(store.tmdbKey)
    var chartKind by mutableStateOf("movie")
        private set
    var chart by mutableStateOf("trending")
        private set
    var genre by mutableIntStateOf(28)
        private set
    val chartItems = mutableStateListOf<TmdbItem>()
    var chartLoading by mutableStateOf(false)
        private set
    var chartError by mutableStateOf<String?>(null)
        private set
    var chartEnd by mutableStateOf(false)
        private set
    private var chartPage = 0
    private var chartGen = 0

    fun charts(): List<ChartDef> = Tmdb.CHARTS.filter { chartKind == "movie" || !it.movieOnly }
    fun genres(): List<Pair<Int, String>> = if (chartKind == "movie") Tmdb.MOVIE_GENRES else Tmdb.TV_GENRES

    fun saveTmdbKey(k: String) {
        val key = k.trim()
        store.tmdbKey = key
        tmdbKey = key
        tmdb = Tmdb(key)
        if (key.isNotEmpty()) loadChart(true) else chartItems.clear()
    }

    fun selectChartKind(k: String) {
        if (k == chartKind) return
        chartKind = k
        if (charts().none { it.id == chart }) chart = "trending"
        if (genres().none { it.first == genre }) genre = genres().first().first
        loadChart(true)
    }

    fun selectChart(c: String) {
        if (c == chart) return
        chart = c
        loadChart(true)
    }

    fun selectGenre(g: Int) {
        if (g == genre) return
        genre = g
        loadChart(true)
    }

    fun loadChart(reset: Boolean) {
        if (tmdbKey.isBlank()) return
        if (reset) {
            chartGen++
            chartItems.clear()
            chartPage = 0
            chartEnd = false
            chartError = null
            chartLoading = false
        }
        if (chartLoading || chartEnd) return
        val gen = chartGen
        val kind = chartKind
        val c = chart
        val g = genre
        val next = chartPage + 1
        chartLoading = true
        chartError = null
        viewModelScope.launch {
            try {
                val (list, pages) = withContext(Dispatchers.IO) { tmdb.chart(kind, c, g, next) }
                if (gen != chartGen) return@launch
                chartPage = next
                val known = chartItems.mapTo(HashSet()) { it.type + it.id }
                chartItems.addAll(list.filter { known.add(it.type + it.id) })
                if (next >= pages || list.isEmpty()) chartEnd = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: TmdbException) {
                if (gen == chartGen) chartError = e.message
            } finally {
                if (gen == chartGen) chartLoading = false
            }
        }
    }

    /** Z žebříčku rovnou hledat na Webshare. */
    fun searchFor(title: String, series: Boolean) {
        cat = if (series) Cat.SERIALY else Cat.FILMY
        tab = 0
        search(title)
    }

    // ---------- historie a oblíbené ----------
    fun removeHistory(q: String) {
        history.clear()
        history.addAll(store.removeHistory(q))
    }

    fun clearHistory() {
        store.clearHistory()
        history.clear()
    }

    fun isFavorite(ident: String) = favorites.any { it.ident == ident }

    fun isAdultFavorite(f: WsFile) = f.adult || NameParser.looksAdult(f.name)

    fun toggleFavorite(f: WsFile) {
        val i = favorites.indexOfFirst { it.ident == f.ident }
        if (i >= 0) favorites.removeAt(i)
        else favorites.add(0, f.copy(adult = f.adult || cat == Cat.EROTIKA || NameParser.looksAdult(f.name)))
        store.saveFavorites(favorites.toList())
    }
}

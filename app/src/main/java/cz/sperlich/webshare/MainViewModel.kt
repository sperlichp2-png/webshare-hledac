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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.async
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

const val TAB_SEARCH = 0
const val TAB_CHARTS = 1
const val TAB_MOJE = 2
const val TAB_FILES = 3
const val TAB_ACCOUNT = 4
const val TAB_HOME = 5
const val TAB_HISTORY = 6
const val TAB_WATCHING = 7

class MainViewModel(app: Application) : AndroidViewModel(app) {
    companion object {
        const val PAGE = 100
        /** Dostupnost se nepodařilo ověřit (výpadek) – film se neschovává. */
        const val AVAIL_UNKNOWN = -2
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
    var tab by mutableIntStateOf(TAB_HOME)
    var focusSearch by mutableStateOf(false)
    /** Otevřená stránka nastavení, null = menu. */
    var accountPage by mutableStateOf<Page?>(null)
    // Otevřená okna drží ViewModel, ať se po návratu z přehrávače nezavřou ani při znovuvytvoření obrazovky.
    var detail by mutableStateOf<Item?>(null)
    var versionsReq by mutableStateOf<VersionsRequest?>(null)
    var seriesReq by mutableStateOf<SeriesRequest?>(null)

    /** Dotaz „od času / od začátku / jiná kvalita“. exact = přesně tenhle soubor (historie), ne další díl. */
    class Resume(val w: Watch, val tv: Boolean, val exact: Boolean)
    var resume by mutableStateOf<Resume?>(null)
    fun askResume(w: Watch, tv: Boolean, exact: Boolean = false) { resume = Resume(w, tv, exact) }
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

    init {
        Private.clean(app)
        Tmdb.cacheDir = app.cacheDir
        store.showAdult = false // po otevření appky je 18+ vždy zamčené
    }
    var showAdult by mutableStateOf(false)
        private set

    /** Po návratu do appky: vypršelo odemčení 18+? */
    fun recheckAdult() {
        if (showAdult && !store.showAdult) setAdultVisible(false)
    }

    fun categories(): List<Cat> = Cat.entries.filter { showAdult || it != Cat.EROTIKA }

    fun setAdultVisible(on: Boolean) {
        showAdult = on
        store.showAdult = on
        if (!on) {
            // Po zamčení nesmí na obrazovce zůstat ani poslední hledání.
            clearSearch()
            tvMatches.clear()
            detail = null
            versionsReq = null
            seriesReq = null
            if (cat == Cat.EROTIKA) selectCat(Cat.VIDEO)
        }
    }

    /** Technické údaje souborů (jazyk zvuku, rozlišení) – pro nabídku verzí jako v Kodi. */
    val infoCache = mutableStateMapOf<String, FileInfo>()
    var grouped by mutableStateOf(true)

    /** Rozkoukané filmy a díly (Pokračovat v přehrávání). */
    val watching = mutableStateListOf<Watch>().apply { addAll(WatchStore.list(app)) }

    /** Znovu načte seznamy z úložiště (změnila je synchronizace). */
    fun reloadLists() {
        reloadWatching()
        favorites.clear()
        favorites.addAll(store.favorites())
        folders.clear()
        folders.addAll(store.folders())
    }

    fun reloadWatching() {
        watching.clear()
        watching.addAll(WatchStore.list(getApplication()))
    }

    // ---------- profily ----------
    var kidsAsk by mutableStateOf(false)
    /** Rovnou pustit rozkoukaný titul (plocha televize, dětský profil). */
    var playNow by mutableStateOf<Pair<Watch, Profile>?>(null)

    fun switchProfile(p: Profile) {
        kidsAsk = false
        resume = null
        accountPage = null
        setAdultVisible(false)
        clearSearch()
        detail = null; versionsReq = null; seriesReq = null
        Profile.set(getApplication(), p)
        tab = TAB_HOME
        reloadLists()
        history.clear(); history.addAll(store.history())
        shelfJob?.cancel()
        shelfFor = ""
        shelves.clear()
        hiddenShelves = Shelves.hidden(getApplication())
        WatchNext.update(getApplication())
    }

    val kidTales = mutableStateListOf<TmdbItem>()
    val kidShows = mutableStateListOf<TmdbItem>()
    val kidMovies = mutableStateListOf<TmdbItem>()
    private var kidsJob: Job? = null

    /** Řady dětského profilu. Co na Webshare není, se vůbec neukáže. */
    fun loadKids() {
        if (tmdbKey.isBlank() || kidsJob?.isActive == true || kidTales.size + kidShows.size + kidMovies.size > 0) return
        val t = tmdb
        kidsJob = viewModelScope.launch {
            val gate = kotlinx.coroutines.sync.Semaphore(4)
            for ((list, kind, chart) in listOf(Triple(kidTales, "movie", "pohadky"), Triple(kidShows, "tv", "deti_serialy"), Triple(kidMovies, "movie", "deti_filmy"))) launch {
                for (page in 1..2) {
                    val got = withContext(Dispatchers.IO) { try { t.chart(kind, chart, 0, page).first } catch (e: TmdbException) { emptyList() } }
                        .filter { it.poster.isNotEmpty() && list.none { o -> o.id == it.id } }
                    val ok = got.map { i ->
                        async(Dispatchers.IO) {
                            gate.acquire()
                            try { countOnWebshare(i) > 0 } catch (e: WebshareException) { false } finally { gate.release() }
                        }
                    }
                    got.forEachIndexed { n, i -> if (ok[n].await()) list.add(i) }
                }
            }
        }
    }

    /** Filmy i seriály z TMDB podle názvu (hlídání). */
    suspend fun findAny(text: String): List<TmdbItem> = withContext(Dispatchers.IO) {
        try {
            val m = tmdb.page("search/movie", mapOf("query" to text), 1, "movie").first
            val s = tmdb.findTv(text)
            val q = normTitle(text)
            (m.take(12) + s.take(8)).filter { it.year.isNotEmpty() }.sortedByDescending { normTitle(it.title) == q || normTitle(it.original) == q }.take(14)
        } catch (e: TmdbException) { emptyList() }
    }

    suspend fun isThere(t: TmdbItem): Boolean = withContext(Dispatchers.IO) {
        try { Hlidac.isThere({ q, n, o -> api.search(q, "video", "", n, o) }, t.asFav(), listOf(t.title, t.original).distinct()) } catch (e: WebshareException) { false }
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

    private var pendingHistory: String? = null

    /** Seriály z TMDB, které odpovídají hledání – nabízí se nad výsledky (jako v Kodi). */
    val tvMatches = mutableStateListOf<TmdbItem>()
    var openShow by mutableStateOf<SeriesRequest?>(null)
    var openFav by mutableStateOf<FavTitle?>(null)
    private var tvMatchJob: kotlinx.coroutines.Job? = null

    private fun findShows(text: String) {
        tvMatchJob?.cancel()
        tvMatches.clear()
        val key = tmdbKey
        if (key.isBlank() || cat == Cat.EROTIKA || NameParser.looksAdult(text)) return
        tvMatchJob = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) {
                try { Tmdb(key).findTv(text) } catch (e: TmdbException) { emptyList() }
            }
            val q = normTitle(text)
            val near = found.filter { normTitle(it.title).contains(q) || normTitle(it.original).contains(q) }
                .sortedByDescending { normTitle(it.title) == q || normTitle(it.original) == q }.take(5)
            // Nabídnout jen seriály, které na Webshare opravdu jsou (při výpadku raději ukázat).
            val there = near.map { t ->
                async(Dispatchers.IO) { try { countOnWebshare(t) != 0 } catch (e: WebshareException) { true } }
            }
            near.forEachIndexed { i, t -> if (there[i].await()) tvMatches.add(t) }
        }
    }

    // ---------- hledání ----------
    fun search(q: String = query) {
        val text = q.trim()
        if (text.isEmpty()) return
        query = text
        searchedQuery = text
        // Hledání pro dospělé se do historie neukládá: ani v Erotice, ani když je zapnuté 18+ (tam se nedá poznat,
        // co je pro dospělé), ani když většina nalezených souborů vypadá jako obsah pro dospělé.
        pendingHistory = if (!showAdult && cat != Cat.EROTIKA && !NameParser.looksAdult(text)) text else null
        findShows(text)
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
                    // Při filtrech (Seriály, kvalita, jazyk) se další stránky berou souběžně, ať se čeká jen jednou.
                    val batch = if (pages == 0) 1 else 2
                    val startOffset = offset
                    val results = withContext(Dispatchers.IO) {
                        coroutineScope {
                            (0 until batch).map { k ->
                                async {
                                    try {
                                        api.search(q, c, s, PAGE, startOffset + k * PAGE)
                                    } catch (e: WebshareException) {
                                        if (k == 0) throw e else null
                                    }
                                }
                            }.awaitAll()
                        }
                    }
                    if (gen != generation) return@launch
                    for (res in results) {
                        if (res == null) break
                        total = res.total
                        offset += PAGE
                        val known = items.mapTo(HashSet()) { it.f.ident }
                        items.addAll(res.files.filter { known.add(it.ident) }.map { Item.of(it) })
                        if (res.files.size < PAGE || offset >= res.total) { endReached = true; break }
                    }
                    if (pages == 0) {
                        pendingHistory?.let { h ->
                            val n = items.size
                            if (n > 0 && items.count { NameParser.looksAdult(it.f.name) } * 4 < n) {
                                history.clear()
                                history.addAll(store.addHistory(h))
                            }
                            pendingHistory = null
                        }
                    }
                    pages += batch
                } while (!endReached && visible().size - before < 15 && pages < 6)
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
    var chartPage = 0
        private set
    private val availJobs = mutableListOf<kotlinx.coroutines.Job>()
    private var chartGen = 0

    /** Počet verzí filmu na Webshare (bez trailerů): -1 = ověřuje se. */
    val chartAvail = mutableStateMapOf<String, Int>()
    var onlyAvailable by mutableStateOf(store.onlyAvailable)
        private set
    private val availSem = kotlinx.coroutines.sync.Semaphore(6)

    fun setOnlyAvail(on: Boolean) {
        onlyAvailable = on
        store.onlyAvailable = on
    }

    /** Řazení žebříčku: rank (pořadí žebříčku), rating, new, name. */
    var chartSort by mutableStateOf("rank")
    var chartMinRating by mutableIntStateOf(0)

    fun chartVisible(): List<TmdbItem> {
        var l = if (onlyAvailable) chartItems.filter { t -> (chartAvail[t.type + t.id] ?: -1).let { it > 0 || it == AVAIL_UNKNOWN } } else chartItems.toList()
        if (chartMinRating > 0) l = l.filter { it.rating >= chartMinRating }
        return when (chartSort) {
            "rating" -> l.sortedWith(compareByDescending<TmdbItem> { it.rating }.thenByDescending { it.votes })
            "new" -> l.sortedByDescending { it.year }
            "name" -> l.sortedBy { NameParser.stripDiacritics(it.title).lowercase() }
            else -> l
        }
    }

    fun chartChecking(): Int = chartItems.count { (chartAvail[it.type + it.id] ?: -1) == -1 }

    /** Dostupnost se pamatuje (co je, tři dny; co není, půl dne) – po spuštění se nemusí ověřovat všechno znovu. */
    private val availPrefs = app.getSharedPreferences("dostupnost", android.content.Context.MODE_PRIVATE)

    private fun knownAvail(key: String): Int? {
        val (n, at) = availPrefs.getString(key, null)?.split(':')?.mapNotNull { it.toLongOrNull() }?.takeIf { it.size == 2 } ?: return null
        val age = System.currentTimeMillis() - at
        return n.toInt().takeIf { age < if (n > 0) 3 * 86_400_000L else 43_200_000L }
    }

    private fun saveAvail(key: String, n: Int) {
        val e = availPrefs.edit()
        if (availPrefs.all.size > 3000) e.clear()
        e.putString(key, "$n:${System.currentTimeMillis()}").apply()
    }

    private fun countOnWebshare(t: TmdbItem): Int = knownAvail(t.type + t.id) ?: run {
        val search = { q: String, n: Int, o: Int -> api.search(q, "video", "", n, o) }
        val names = listOf(t.title, t.original)
        val n = if (t.type == "tv") SeriesFinder.showFiles(search, names) else SeriesFinder.movieFiles(search, names, t.year, deep = false).size
        saveAvail(t.type + t.id, n)
        n
    }

    /** Seriál, u kterého se při otevření nic nenašlo, se přestane nabízet. */
    fun showMissing(id: Int) {
        saveAvail("tv$id", 0)
        chartAvail["tv$id"] = 0
        homeKids.removeAll { it.id == id && it.type == "tv" }
        homePopular.removeAll { it.id == id && it.type == "tv" }
        tvMatches.removeAll { it.id == id }
    }

    private fun checkAvailability(list: List<TmdbItem>) {
        list.forEach { t ->
            val key = t.type + t.id
            if (chartAvail.containsKey(key)) return@forEach
            knownAvail(key)?.let { chartAvail[key] = it; return@forEach }
            chartAvail[key] = -1
            availJobs += viewModelScope.launch {
                availSem.acquire()
                try {
                    var n = AVAIL_UNKNOWN
                    for (attempt in 0..1) {
                        try {
                            n = withContext(Dispatchers.IO) { countOnWebshare(t) }
                            break
                        } catch (e: CancellationException) {
                            throw e // přepnutý žebříček: nic nezapisovat (dřív film zůstal označený „není“)
                        } catch (e: Exception) {
                            if (attempt == 0) kotlinx.coroutines.delay(1500)
                        }
                    }
                    chartAvail[key] = n
                } finally {
                    availSem.release()
                }
            }
        }
    }

    // ---------- domovská obrazovka ----------
    val homeKids = mutableStateListOf<TmdbItem>()
    val homePopular = mutableStateListOf<TmdbItem>()
    var homeError by mutableStateOf<String?>(null)
        private set
    private var homeJob: Job? = null
    private var homeKey = ""
    val art = mutableStateMapOf<String, Art>()
    private val artAsked = HashSet<String>()

    private fun <T> mix(a: List<T>, b: List<T>): List<T> =
        (0 until maxOf(a.size, b.size)).flatMap { listOfNotNull(a.getOrNull(it), b.getOrNull(it)) }

    fun loadHome(force: Boolean = false) {
        val key = tmdbKey
        if (key.isBlank() || (!force && homeKey == key && homePopular.isNotEmpty())) return
        if (homeJob?.isActive == true && homeKey == key) return
        homeKey = key
        homeError = null
        homeJob?.cancel()
        homeJob = viewModelScope.launch {
            val t = tmdb
            try {
                val (kids, popular) = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val a = async { t.chart("tv", "kids", 0, 1).first }
                        val b = async { t.chart("movie", "kids", 0, 1).first }
                        val c = async { t.chart("movie", "trending", 0, 1).first }
                        val d = async { t.chart("tv", "trending", 0, 1).first }
                        mix(a.await(), b.await()).filter { it.poster.isNotEmpty() }.take(24) to
                            mix(c.await(), d.await()).filter { it.poster.isNotEmpty() }.take(24)
                    }
                }
                homeKids.clear(); homeKids.addAll(kids.distinctBy { it.type + it.id }.filter { knownAvail(it.type + it.id) != 0 })
                homePopular.clear(); homePopular.addAll(popular.distinctBy { it.type + it.id }.filter { knownAvail(it.type + it.id) != 0 })
                // Tituly, které na Webshare nejsou, z řad postupně zmizí.
                val sem = kotlinx.coroutines.sync.Semaphore(3)
                (homeKids + homePopular).distinctBy { it.type + it.id }.forEach { item ->
                    launch {
                        sem.acquire()
                        try {
                            val n = withContext(Dispatchers.IO) { countOnWebshare(item) }
                            chartAvail[item.type + item.id] = n
                            if (n == 0) {
                                homeKids.removeAll { it.id == item.id && it.type == item.type }
                                homePopular.removeAll { it.id == item.id && it.type == item.type }
                            }
                        } catch (e: WebshareException) {
                            // neověřeno – nechat
                        } finally {
                            sem.release()
                        }
                    }
                }
            } catch (e: TmdbException) {
                homeError = e.message
                homeKey = ""
            }
        }
    }

    // ---------- řady pod sebou ----------
    val shelves = mutableStateListOf<Shelf>()
    var hiddenShelves by mutableStateOf(Shelves.hidden(app))
    private var shelfJob: Job? = null
    private var shelfFor = ""
    private val shelfGate = kotlinx.coroutines.sync.Semaphore(6)

    fun shelfVisible(s: Shelf) = (if (s.id.startsWith("dop:")) "dop" else s.id) !in hiddenShelves && !(s.state == 2 && s.items.isEmpty())

    /** Sestaví řady podle toho, co se v tomto profilu sleduje a co je v oblíbených. */
    fun loadShelves() {
        val key = tmdbKey + Profile.current(getApplication()).id
        if (tmdbKey.isBlank() || shelfFor == key || shelfJob?.isActive == true) return
        val t = tmdb
        shelfJob = viewModelScope.launch {
            val seen = (watching.toList() + WatchHistory.read(getApplication())).distinctBy { it.key }.take(8)
            val favs = FavTitles.read(getApplication()).filter { !it.adult && it.tmdbId != null }.take(6)
            val seeds = withContext(Dispatchers.IO) {
                seen.map { w -> async { findArt(w)?.let { a -> a.tmdbId?.let { Shelves.Seed(if (w.episode != null) "tv" else "movie", it, a.title) } } } }.awaitAll().filterNotNull() +
                    favs.map { Shelves.Seed(if (it.series) "tv" else "movie", it.tmdbId!!, it.title) }
            }.distinctBy { it.type + it.id }
            val genres = withContext(Dispatchers.IO) { seeds.map { s -> async { s.type to t.genresOf(s.type, s.id) } }.awaitAll() }
            shelves.clear()
            shelves.addAll(
                Shelves.build(
                    // Prostřídat nedávno sledované a oblíbené, ať nejsou doporučení pořád podle jednoho.
                    mix(seeds.take(seen.size), seeds.drop(seen.size)).ifEmpty { seeds },
                    Shelves.taste(genres.filter { it.first == "movie" }.map { it.second }),
                    Shelves.taste(genres.filter { it.first == "tv" }.map { it.second }), java.time.LocalDate.now().monthValue,
                )
            )
            shelfFor = key
        }
    }

    /** Naplní řadu, když se k ní doroluje: jen tituly, které na Webshare jsou a nejsou viděné ani v jiné řadě. */
    fun fill(s: Shelf) {
        if (s.state == 1 || s.state == 2) return
        s.state = 1
        val t = tmdb
        viewModelScope.launch {
            val got = withContext(Dispatchers.IO) { try { s.load(t) } catch (e: TmdbException) { null } }
            if (got == null) { s.state = 3; return@launch }
            val used = (homePopular + shelves.filter { it !== s }.flatMap { it.items }).map { it.type + it.id }.toSet()
            val list = got.filter { it.poster.isNotEmpty() && it.type + it.id !in used }
                .filter { it.type == "tv" || !Watched.hasMovie(getApplication(), listOf(it.title, it.original), it.year) }
            val ok = list.map { i ->
                async(Dispatchers.IO) { shelfGate.acquire(); try { countOnWebshare(i) > 0 } catch (e: WebshareException) { false } finally { shelfGate.release() } }
            }
            list.forEachIndexed { n, i -> if (ok[n].await()) s.items.add(i) }
            s.state = 2
        }
    }

    /** Najde titul v TMDB podle názvu souboru. Blokující. */
    private fun findArt(w: Watch): Art? {
        art[w.key]?.let { return it }
        val t = tmdb
        return try {
            val q = normTitle(w.showTitle)
            val series = w.episode != null
            val list = if (series) t.findTv(w.showTitle) else t.page("search/movie", mapOf("query" to w.showTitle), 1, "movie").first
            val same = list.filter { normTitle(it.title) == q || normTitle(it.original) == q }
            val year = NameParser.year(w.name)?.toString()
            ((if (!series && year != null) same.firstOrNull { it.year == year } else null) ?: same.firstOrNull())
                ?.let { Art(it.poster, it.backdrop, it.overview, it.id, it.title) }
        } catch (e: TmdbException) {
            artAsked.remove(w.key)
            null
        }
    }

    /** Obrázek k rozkoukanému titulu. */
    fun loadArt(w: Watch) {
        if (tmdbKey.isBlank() || !artAsked.add(w.key)) return
        viewModelScope.launch {
            withContext(Dispatchers.IO) { findArt(w) }?.let {
                art[w.key] = it
                ArtStore.put(getApplication(), w.key, it)
            }
        }
    }


    /** Údaje o filmu pro stránku filmu (jen při přesné shodě názvu). */
    suspend fun findMovie(req: VersionsRequest): TmdbItem? {
        val name = req.query ?: req.title.replace(Regex("\\s*\\([12][0-9]{3}\\)$"), "")
        if (tmdbKey.isBlank() || showAdult || NameParser.looksAdult(name)) return null
        val year = req.year.ifEmpty { NameParser.year(req.title)?.toString().orEmpty() }
        val t = tmdb
        return try {
            withContext(Dispatchers.IO) {
                val q = normTitle(name)
                val same = t.page("search/movie", mapOf("query" to name), 1, "movie").first
                    .filter { normTitle(it.title) == q || normTitle(it.original) == q }
                if (req.tmdbId != null) same.firstOrNull { it.id == req.tmdbId } ?: same.firstOrNull()
                else if (year.isNotEmpty()) same.firstOrNull { it.year == year } else same.firstOrNull()
            }
        } catch (e: TmdbException) {
            null
        }
    }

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
            availJobs.forEach { it.cancel() }
            availJobs.clear()
            chartAvail.keys.filter { (chartAvail[it] ?: 0) < 0 }.forEach { chartAvail.remove(it) }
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
                val fresh = list.filter { known.add(it.type + it.id) }
                chartItems.addAll(fresh)
                checkAvailability(fresh)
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
        versionsReq = null
        seriesReq = null
        detail = null
        cat = if (series) Cat.SERIALY else Cat.FILMY
        tab = 0
        search(title)
    }

    // ---------- moje soubory na Webshare ----------
    var myPath by mutableStateOf("/")
        private set
    var myListing by mutableStateOf<MyListing?>(null)
        private set
    var myLoading by mutableStateOf(false)
        private set
    var myError by mutableStateOf<String?>(null)
        private set
    var mySort by mutableStateOf("name")
        private set
    /** Který strom je otevřený: soukromé, nebo veřejné soubory. */
    var myPrivate by mutableStateOf(true)
        private set
    var myBusy by mutableStateOf("")
        private set
    /** Krátká zpráva po akci. */
    var myMsg by mutableStateOf<String?>(null)
    private var myJob: Job? = null

    private suspend fun list(path: String, private: Boolean) = withContext(Dispatchers.IO) {
        api.myFiles(path, private, mySort, if (mySort == "name") "asc" else "desc")
    }

    /** První otevření: soukromé, a když tam nic není, veřejné. */
    fun startMy() {
        loadMy {
            val l = list("/", true)
            if (l.folders.isEmpty() && l.files.isEmpty()) {
                val open = list("/", false)
                if (open.folders.isNotEmpty() || open.files.isNotEmpty()) { myPrivate = false; return@loadMy open }
            }
            l
        }
    }

    fun loadMy(load: (suspend () -> MyListing)? = null) {
        val path = myPath
        val private = myPrivate
        myJob?.cancel()
        myLoading = true
        myError = null
        myJob = viewModelScope.launch {
            try {
                val l = load?.invoke() ?: list(path, private)
                if (path == myPath) myListing = l
            } catch (e: WebshareException) {
                if (myListing == null) myError = e.message else myMsg = e.message
            }
            myLoading = false
        }
    }

    fun openMyFolder(path: String) {
        myPath = if (path.startsWith("/")) path else "/$path"
        myListing = null
        loadMy()
    }

    fun openMyTree(private: Boolean) {
        if (private == myPrivate) return
        myPrivate = private
        openMyFolder("/")
    }

    fun changeMySort(s: String) {
        mySort = s
        loadMy()
    }

    suspend fun foldersIn(dir: String, private: Boolean): List<String> = withContext(Dispatchers.IO) { api.myFiles(dir, private, "name", "asc").folders.map { it.name } }

    /** Akce se soubory: ukáže průběh, po skončení znovu načte složku a řekne výsledek. */
    private fun fileJob(busy: String, work: suspend () -> String) {
        if (myBusy.isNotEmpty()) { myMsg = "Počkej, až skončí předchozí akce."; return }
        myBusy = busy
        viewModelScope.launch {
            myMsg = try { work() } catch (e: WebshareException) { e.message ?: "Nepovedlo se to" }
            myBusy = ""
            loadMy()
        }
    }

    fun createMyFolder(name: String, dir: String = myPath, private: Boolean = myPrivate, done: (Boolean) -> Unit = {}) = fileJob("Vytvářím složku…") {
        var ok = false
        try {
            withContext(Dispatchers.IO) { api.createFolder(WsPath.join(dir, name), private) }
            ok = foldersIn(dir, private).any { it.equals(name, ignoreCase = true) }
        } finally { done(ok) }
        if (ok) "Složka „$name“ je vytvořená" else "Webshare složku přijal, ale ve výpisu zatím není. Zkus to za chvíli."
    }

    fun renameMy(e: Entry, name: String) = fileJob("Přejmenovávám…") {
        withContext(Dispatchers.IO) { api.renameFile(e.ident, name) }
        "Přejmenováno na „$name“"
    }

    fun removeMy(l: List<Entry>) = fileJob("Mažu…") {
        each(l, "Smazáno") { api.removeFile(it.ident) }
    }

    fun moveMy(l: List<Entry>, dir: String, private: Boolean) {
        val from = myPath
        val fromPrivate = myPrivate
        fileJob("Přesouvám…") {
            // Webshare by soubor stejného jména v cíli přepsal, proto se takový přesun neudělá.
            val there = withContext(Dispatchers.IO) { api.myFiles(dir, private, "name", "asc") }.let { d -> (d.folders.map { it.name } + d.files.map { it.name }).map { it.lowercase() }.toSet() }
            val (clash, free) = l.partition { it.name.lowercase() in there }
            val msg = if (free.isEmpty()) "" else each(free, "Přesunuto") { api.moveFile(WsPath.join(from, it.name), fromPrivate, dir, private) }
            listOf(msg, if (clash.isEmpty()) "" else "Nepřesunuto, v cíli už je: " + clash.joinToString { it.name }).filter { it.isNotEmpty() }.joinToString("\n")
        }
    }

    private suspend fun each(l: List<Entry>, done: String, work: (Entry) -> Unit): String {
        var ok = 0
        var error = ""
        for (e in l) try { withContext(Dispatchers.IO) { work(e) }; ok++ } catch (x: WebshareException) { error = "${e.name}: ${x.message}" }
        return if (error.isEmpty()) "$done: $ok" else "$done $ok z ${l.size}. $error"
    }

    var uploading by mutableStateOf(false)
        private set
    var uploadName by mutableStateOf("")
        private set
    var uploadProgress by mutableStateOf(0f)
        private set
    var uploadMsg by mutableStateOf<String?>(null)
        private set

    fun uploadMy(uri: android.net.Uri, name: String, size: Long, private: Boolean) {
        if (uploading) return
        val folder = myPath
        val cr = getApplication<Application>().contentResolver
        uploading = true
        uploadName = name
        uploadProgress = 0f
        uploadMsg = null
        viewModelScope.launch {
            try {
                val ident = withContext(Dispatchers.IO) {
                    api.upload(
                        name, folder, private, size,
                        open = { cr.openInputStream(uri) ?: throw WebshareException("Soubor nejde otevřít") },
                        onProgress = { done ->
                            val pr = (done.toFloat() / size).coerceIn(0f, 1f)
                            if (pr - uploadProgress >= 0.01f || pr >= 1f) {
                                viewModelScope.launch { uploadProgress = pr }
                            }
                        },
                    )
                }
                // Ověřit, že soubor ve složce opravdu je a pod správným jménem.
                val there = withContext(Dispatchers.IO) { api.myFiles(folder, private, "created", "desc").files.firstOrNull { it.ident == ident } }
                if (there != null && there.name != name) withContext(Dispatchers.IO) { api.renameFile(ident, name) }
                uploadMsg = if (there != null) "✔ Nahráno: $name" else "✔ Nahráno: $name. Ve složce se objeví, až ho Webshare zpracuje."
                loadMy()
            } catch (e: WebshareException) {
                uploadMsg = "✖ ${e.message}"
            } catch (e: Exception) {
                uploadMsg = "✖ Nahrávání selhalo"
            } finally {
                uploading = false
            }
        }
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

    // ---------- složky oblíbených ----------
    val folders = mutableStateListOf<String>().apply { addAll(store.folders()) }

    fun addFolder(name: String): String {
        val n = name.trim().take(40)
        if (n.isNotEmpty() && n !in folders) {
            folders.add(n)
            store.saveFolders(folders.toList())
        }
        return n
    }

    fun deleteFolder(name: String) {
        folders.remove(name)
        store.saveFolders(folders.toList())
        for (i in favorites.indices) if (favorites[i].folder == name) favorites[i] = favorites[i].copy(folder = "")
        store.saveFavorites(favorites.toList())
    }

    fun favoriteFolder(ident: String): String? = favorites.firstOrNull { it.ident == ident }?.folder

    /** Přidá do oblíbených do zvolené složky, nebo přesune do jiné složky. */
    fun setFavorite(f: WsFile, folder: String) {
        val i = favorites.indexOfFirst { it.ident == f.ident }
        val adult = f.adult || cat == Cat.EROTIKA || NameParser.looksAdult(f.name)
        if (i >= 0) favorites[i] = favorites[i].copy(folder = folder)
        else favorites.add(0, f.copy(adult = adult, folder = folder))
        store.saveFavorites(favorites.toList())
    }

    fun removeFavorite(ident: String) {
        favorites.removeAll { it.ident == ident }
        store.saveFavorites(favorites.toList())
    }

    fun toggleFavorite(f: WsFile) {
        val i = favorites.indexOfFirst { it.ident == f.ident }
        if (i >= 0) favorites.removeAt(i)
        else favorites.add(0, f.copy(adult = f.adult || cat == Cat.EROTIKA || NameParser.looksAdult(f.name)))
        store.saveFavorites(favorites.toList())
    }
}

package cz.sperlich.webshare

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.TreeMap

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class NahledTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    private fun save(name: String, b: Bitmap) {
        val dir = File("build/nahled").apply { mkdirs() }
        val w = 760
        val s = if (b.width > w) Bitmap.createScaledBitmap(b, w, b.height * w / b.width, true) else b
        File(dir, "$name.jpg").outputStream().use { s.compress(Bitmap.CompressFormat.JPEG, 70, it) }
    }

    private fun draw(v: View): Bitmap {
        val b = Bitmap.createBitmap(v.width.coerceAtLeast(1), v.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        return b
    }

    private fun views(v: View): List<View> = listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    private fun shot(name: String, content: @Composable () -> Unit) {
        rule.setContent { AppTheme(2, false) { Surface(Modifier.fillMaxSize().tvFocusFrame(), color = MaterialTheme.colorScheme.background) { content() } } }
        rule.waitForIdle()
        rule.runOnIdle { save(name, draw(rule.activity.window.decorView)) }
    }

    /** Jako na televizi: ovladač (bez dotyku), po stisku šipky musí být vidět rámeček. */
    private fun tvShot(name: String, keys: List<Int>, content: @Composable () -> Unit) {
        tv()
        rule.setContent { AppTheme(2, false) { Surface(Modifier.fillMaxSize().tvFocusFrame(), color = MaterialTheme.colorScheme.background) { content() } } }
        rule.waitForIdle()
        rule.runOnUiThread {
            val d = rule.activity.window.decorView
            val info = View::class.java.getDeclaredField("mAttachInfo").apply { isAccessible = true }.get(d)
            info.javaClass.getDeclaredField("mInTouchMode").apply { isAccessible = true }.setBoolean(info, false)
            android.view.ViewTreeObserver::class.java.getDeclaredMethod("dispatchOnTouchModeChanged", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(d.viewTreeObserver, false)
        }
        rule.runOnUiThread { rule.activity.window.decorView.requestFocus(View.FOCUS_DOWN) }
        rule.waitForIdle()
        keys.forEach { k ->
            rule.runOnUiThread {
                val d = rule.activity.window.decorView
                d.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, k))
                d.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, k))
            }
            rule.waitForIdle()
        }
        val f = rule.onAllNodes(androidx.compose.ui.test.isFocused()).fetchSemanticsNodes()
        println("OVLADAC $name dotyk=${rule.activity.window.decorView.isInTouchMode} vybrano=${f.map { it.boundsInRoot }}")
        var amber = 0
        rule.runOnIdle {
            val b = draw(rule.activity.window.decorView)
            save(name, b)
            for (x in 0 until b.width step 2) for (y in 0 until b.height step 2) if (b.getPixel(x, y) == 0xFFFFC24B.toInt()) amber++
        }
        println("OVLADAC body $name: $amber")
    }

    private fun tv() = org.robolectric.Shadows.shadowOf(app.getSystemService(Context.UI_MODE_SERVICE) as android.app.UiModeManager)
        .setCurrentModeType(android.content.res.Configuration.UI_MODE_TYPE_TELEVISION)

    private fun file(id: String, n: String) = WsFile(id, n, "mkv", 1_500_000_000L, "")
    private val eps = (1..8).map { Item.of(file("e$it", "Nocni.vlak.S02E%02d.1080p.CZ.dabing.mkv".format(it))) }

    private fun vm(): MainViewModel {
        WatchStore.save(app, listOf(
            Watch("e4", "Nocni.vlak.S02E04.1080p.CZ.mkv", "Noční vlak S02E04", "", "mkv", 1, 1_400_000, 2_600_000, 9),
            Watch("m1", "Majak (2019) CZ dabing.mkv", "Maják", "", "mkv", 1, 2_000_000, 5_000_000, 8),
            Watch("h7", "Hlubina S01E07 CZ.mkv", "Hlubina S01E07", "", "mkv", 1, 0, 0, 7, done = true),
        ))
        val v = MainViewModel(app)
        val t = { i: Int, n: String, k: String -> TmdbItem(i, k, n, n, "2024", "", "", "", 7.5, 100, emptyList()) }
        v.homeKids.addAll(listOf(t(1, "Myška Fanka", "tv"), t(2, "Drak Bublina", "movie"), t(3, "Měsíček", "tv"), t(4, "Kocour Zrzek", "tv")))
        v.homePopular.addAll(listOf(t(5, "Poslední sníh", "movie"), t(6, "Závěj", "tv"), t(7, "Jízdní řád", "movie")))
        return v
    }

    @Composable
    private fun Home(v: MainViewModel) = HomeTab(v, {}, {}, {}, {}, {}, {})

    @Composable
    private fun Serial() = SeriesPage(
        "Noční vlak", null, false, null, emptyList(), {}, FavTitle(true, "Noční vlak", "Noční vlak"), "Pokračovat 4. dílem", false, {},
        listOf(1, 2), mapOf(1 to Triple(emptyList(), TreeMap(eps.take(3).associate { it.episode!!.second to listOf(it) }), 3), 2 to Triple(emptyList(), TreeMap(eps.associate { it.episode!!.second to listOf(it) }), 8)),
        2, {}, epInfo = mapOf(1 to ("Odjezd" to ""), 4 to ("Zastávka na znamení" to "")), watch = vm().watching.first(), onClose = {}, onPack = {}, onEpisode = { _, _ -> },
    )

    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun domuTelefon() { val v = vm(); shot("1-domu-telefon") { Home(v) } }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun domuTv() { val v = vm(); tvShot("2-domu-tv", listOf(20, 20, 22)) { Home(v) } }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun serialTelefon() = shot("3-serial-telefon") { Serial() }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun serialTv() = tvShot("4-serial-tv", listOf(20, 22, 22)) { Serial() }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun hledani() { val v = vm(); shot("5-hledat") { SearchScreen(v, {}, {}, {}, {}) } }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun ucet() { val v = vm(); shot("6-ucet") { AccountScreen(v) } }

    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun historie() {
        val v = vm()
        val now = System.currentTimeMillis()
        val den = 86_400_000L
        WatchHistory.save(app, listOf(
            Watch("e4", "Nocni.vlak.S02E04.mkv", "x", "", "mkv", 1, 1_400_000, 2_600_000, now),
            Watch("e3", "Nocni.vlak.S02E03.mkv", "x", "", "mkv", 1, 0, 0, now - 1, done = true),
            Watch("m1", "Majak 2019.mkv", "x", "", "mkv", 1, 0, 0, now - den, done = true),
            Watch("h7", "Hlubina S01E07.mkv", "x", "", "mkv", 1, 0, 0, now - 4 * den, done = true),
        ))
        shot("9-historie") { androidx.compose.foundation.layout.Column { MojeSwitch(v); WatchHistoryScreen(v, {}, {}) } }
    }

    @Test fun historiePravidla() {
        WatchHistory.clear(app)
        Storage(app).showAdult = false
        WatchStore.upsert(app, Watch("a", "Majak 2019.mkv", "Maják", "", "mkv", 1, 60_000, 600_000, 1))
        WatchStore.finish(app, Watch("a", "Majak 2019.mkv", "Maják", "", "mkv", 1, 0, 0, 2))
        assertTrue(WatchHistory.read(app).single().done)
        assertTrue(WatchStore.list(app).none { it.ident == "a" })
        WatchHistory.add(app, Watch("p", "Some.porn.mkv", "x", "", "mkv", 1, 60_000, 600_000, 3))
        assertEquals(1, WatchHistory.read(app).size)
        val d = java.time.LocalDate.of(2026, 12, 23)
        assertEquals(listOf("Dnes", "Včera", "Neděle 20. 12."), listOf(0L, 1L, 3L).map { dayLabel(d.minusDays(it), d) })
    }

    /** Dlouhý seriál: 38 sérií, některé díly chybí. */
    @Composable
    private fun Dlouhy() {
        val e = listOf(1, 3, 4).associateWith { n -> listOf(Item.of(file("d$n", "Dlouhy.S03E0$n.CZ.mkv"))) }
        val show = SeriesFinder.Show(1, "Dlouhý seriál", listOf("Dlouhý seriál"), (1..38).toList(), emptyList(), rating = 8.0, overview = "Popis seriálu, který má hodně sérií.", loaded = setOf(1, 2, 3))
        SeriesPage(
            "Dlouhý seriál", show, false, null, emptyList(), {}, FavTitle(true, "Dlouhý seriál", "x"), "Přehrát 1. díl", false, {},
            (1..38).toList(), mapOf(3 to Triple(emptyList(), TreeMap(e), 3)), 3, {}, vm = vm(),
            epInfo = mapOf(1 to ("1. epizoda" to ""), 2 to ("2. epizoda" to ""), 3 to ("Vlastní název" to "")), watch = null, onClose = {}, onPack = {}, onEpisode = { _, _ -> },
        )
    }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun dlouhySerialTv() = tvShot("f-dlouhy-tv", emptyList()) { Dlouhy() }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun dlouhySerialTelefon() = shot("g-dlouhy-telefon") { Dlouhy() }

    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun dotazPokracovat() {
        val v = vm()
        rule.setContent { AppTheme(2, false) { ResumeDialog(v) {} } }
        fun texts() = rule.onAllNodes(androidx.compose.ui.test.hasClickAction()).fetchSemanticsNodes()
            .flatMap { n -> n.config.getOrElse(androidx.compose.ui.semantics.SemanticsProperties.Text) { emptyList() }.map { it.text } }
        rule.runOnUiThread { v.askResume(v.watching[0], false) }
        rule.waitForIdle()
        assertEquals(listOf("Pokračovat od 23:20", "Od začátku", "Vybrat jiný díl", "Jiný jazyk nebo kvalita", "Zavřít"), texts())
        rule.runOnUiThread { v.askResume(v.watching[2], false) }
        rule.waitForIdle()
        assertEquals(listOf("Pustit další díl", "Znovu tento díl", "Vybrat jiný díl", "Jazyk a kvalita dalšího dílu", "Zavřít"), texts())
        val r = versionsFor(v, v.watching[0], false)
        assertEquals(2 to 4, r.episode)
        assertEquals(1_400_000L, r.resumeAt)
        assertEquals(1 to 8, versionsFor(v, v.watching[2], true).episode)
    }

    /** Stejné odpovědi, jaké 23. 12. 2026 vracel Webshare. */
    @Test fun simpsonovi() {
        fun f(n: String, mb: Long = 250) = WsFile(n, n, n.substringAfterLast('.'), mb * 1024 * 1024, "")
        val t = listOf("Simpsonovi", "The Simpsons")
        assertTrue(SeriesFinder.matches("The.Simpsons.S38E12.720p.HEVC.x265-MeGusta.mkv", t))
        assertTrue(SeriesFinder.matches("33x23 S Lokim nejsou žerty-The Simpsons - The good, the Bart, and the Loki.mkv", t))
        assertFalse(SeriesFinder.matches("Fortnite.x.The.Simpsons.S01E01.1080p.mkv", t))
        assertFalse(SeriesFinder.matches("Grimm S01E01.mkv", t))
        // Cizí seriály na konci výsledků = shody došly; total 1000 neznamená, že něco chybí.
        val s38 = SearchResult(1000, (1..20).map { f("The.Simpsons.S38E12.v$it.mkv") } + (1..3).map { f("The.Challenge.S38E1$it.mkv") })
        assertTrue(SeriesFinder.exhausted("The Simpsons S38", s38, 100))
        assertFalse(SeriesFinder.exhausted("The Simpsons S38", SearchResult(1000, s38.files.take(20)), 100))
        assertTrue(SeriesFinder.exhausted("The Simpsons", SearchResult(62, s38.files.take(20)), 100))
        // Dostupnost: samé obrázky, film a cizí seriály = není.
        var asked = 0
        val none = { q: String, _: Int, _: Int -> asked++; if (q.contains("S01")) SearchResult(1000, listOf(f("Grimm S01E01.mkv"))) else SearchResult(59, listOf(f("Simpsonovi ve filmu 2007 CZ.avi", 700), f("The.Simpsons.S01E01.mkv.jpg", 0))) }
        assertEquals(0, SeriesFinder.showFiles(none, t))
        assertEquals(2, asked)
        assertEquals(20, SeriesFinder.showFiles({ _, _, _ -> s38 }, t))
        // Krátké díly nejsou ukázky, speciál je díl 0.
        assertFalse(NameParser.isTrailer("Krtecek S01E05.avi", 45L * 1024 * 1024))
        assertTrue(NameParser.isTrailer("the.simpsons.s38e08.1080p.web.h264-cakes-sample.mkv", 28L * 1024 * 1024))
        assertTrue(NameParser.isTrailer("Majak 2019.mkv", 45L * 1024 * 1024))
        assertEquals(34 to 0, NameParser.episode("Simpsonovi s34e00.mkv"))
        assertEquals(1 to 5, NameParser.episode("Serial 1x05.mkv"))
    }

    // ---------- profily, hlídání, plocha televize ----------
    private fun kidsVm(): MainViewModel {
        val v = vm()
        val kids = Profile.fix(app, Profile.DETI)
        WatchStore.save(kids, listOf(Watch("k1", "Mala.liska.S01E03.CZ.mkv", "Malá liška", "", "mkv", 1, 200_000, 600_000, 9), Watch("k2", "Kouzelny les CZ.mkv", "Kouzelný les", "", "mkv", 1, 900_000, 4_000_000, 8)))
        FavTitles.save(kids, listOf(FavTitle(true, "Malá liška", "Malá liška", 11), FavTitle(false, "Kouzelný les", "Kouzelný les", 12)))
        val t = { i: Int, n: String, k: String -> TmdbItem(i, k, n, n, "2024", "", "x", "", 7.5, 100, emptyList()) }
        v.kidTales.addAll(listOf(t(21, "O hloupém ševci", "movie"), t(22, "Stříbrný klíč", "movie"), t(23, "Tři bratři", "movie")))
        v.kidShows.addAll(listOf(t(31, "Myška Fanka", "tv"), t(32, "Traktůrek", "tv")))
        Profile.set(app, Profile.DETI)
        v.reloadLists()
        return v
    }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun detiTv() { val v = kidsVm(); tvShot("k-deti-tv", listOf(20, 20)) { KidsApp(v, {}, {}, {}) } }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun detiTelefon() { val v = kidsVm(); shot("l-deti-telefon") { KidsApp(v, {}, {}, {}) } }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun hlidaneTelefon() {
        val v = vm()
        Hlidac.save(app, listOf(FavTitle(false, "Zlatovláska", "Zlatovláska", 5, year = "1973"), FavTitle(true, "Dlouhý seriál", "Dlouhý seriál", 6, year = "1989")))
        v.tab = TAB_WATCHING
        shot("m-hlidane") { androidx.compose.foundation.layout.Column { MojeSwitch(v); HlidaneScreen(v) {} } }
    }

    @Test fun profilySeNemichaji() {
        val kids = Profile.fix(app, Profile.DETI)
        val w = { id: String -> Watch(id, "$id S01E01.mkv", id, "", "mkv", 1, 60_000, 600_000, 5) }
        WatchStore.save(app, emptyList()); WatchHistory.save(app, emptyList())
        WatchStore.upsert(kids, w("pohadka"))
        assertTrue(WatchStore.list(app).isEmpty() && WatchHistory.read(app).isEmpty())
        assertEquals(listOf("pohadka"), WatchStore.list(kids).map { it.ident })
        Watched.mark(kids, "x", "Neco S01E01.mkv")
        assertTrue(Watched.raw(app).isEmpty())
        // Po přepnutí čte appka dětské seznamy, video spuštěné dřív se dál píše dospělým.
        val adults = Profile.fix(app, Profile.DOSPELI)
        Profile.set(app, Profile.DETI)
        assertEquals(listOf("pohadka"), WatchStore.list(app).map { it.ident })
        WatchStore.upsert(adults, w("film"))
        assertEquals(listOf("pohadka"), WatchStore.list(app).map { it.ident })
        Profile.set(app, Profile.DOSPELI)
        assertEquals(listOf("film"), WatchStore.list(app).map { it.ident })
        // Přesun dětem i s pozicí.
        WatchStore.giveToKids(app, WatchStore.list(app)[0])
        assertTrue(WatchStore.list(app).isEmpty())
        assertEquals(60_000L, Profile.positions(kids).getLong("film", 0))
        // Synchronizace drží profily zvlášť a starší appka bez dětí nic nesmaže.
        val out = Sync.export(app)
        assertFalse(out.optJSONObject("wat").toString().contains("pohadka"))
        assertTrue(out.optJSONObject("deti").toString().contains("pohadka"))
        Sync.merge(app, org.json.JSONObject())
        assertEquals(2, WatchStore.list(kids).size)
        // Na plochu televize nesmí 18+ ani druhý profil.
        WatchStore.save(app, listOf(w("bezny"), Watch("a", "xxx porn.mkv", "a", "", "mkv", 1, 60_000, 600_000, 9)))
        assertEquals(listOf("bezny"), WatchNext.wanted(app).map { it.ident })
        assertEquals("deti", WatchNext.intent(kids, w("pohadka")).getStringExtra(WatchNext.EXTRA_PROFILE))
    }

    private fun app(name: String) {
        val v = shelfVm()
        Access::class.java.declaredMethods.first { it.name.startsWith("setState") }.apply { isAccessible = true }.invoke(Access, Access.State.ALLOWED)
        set(v, "loggedIn", true)
        tvShot(name, listOf(20)) { App(v) }
    }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun celaTv() = app("p-cela-tv")

    /** Přepnutí tam i zpět jedním klepnutím, bez PINu i když je nastavený, a nic se nenačítá znovu. */
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun prepnutiProfilu() {
        val v = kidsVm()
        v.store.pinHash = "x"
        v.shelves.add(Shelf("x", "Moje řada") { emptyList() }.apply { state = 2 })
        Access::class.java.declaredMethods.first { it.name.startsWith("setState") }.apply { isAccessible = true }.invoke(Access, Access.State.ALLOWED)
        set(v, "loggedIn", true)
        rule.setContent { AppTheme(2, false) { App(v) } }
        rule.onNodeWithText("Dospělí", substring = true).performClick()
        rule.waitForIdle()
        assertEquals(Profile.DOSPELI, Profile.current(app))
        assertEquals(1, v.shelves.size)
        rule.onNodeWithText("Děti").performClick()
        rule.waitForIdle()
        assertEquals(Profile.DETI, Profile.current(app))
        assertEquals(3, v.kidTales.size)
        rule.onNodeWithText("Na co se podíváme?").assertExists()
    }

    // ---------- záloha a stěhování ----------
    @Test fun zalohaBezHesel() {
        val st = Storage(app)
        st.saveLogin("uzivatel1", "tajnytoken"); st.setDiskPass("d1", "tajneheslo"); st.setPin("1234")
        val kids = Profile.fix(app, Profile.DETI)
        FavTitles.save(app, listOf(FavTitle(false, "Maják", "Maják", 5), FavTitle(false, "Něco", "x", 6, adult = true)))
        FavTitles.save(kids, listOf(FavTitle(true, "Krtek", "Krtek", 7)))
        Profile.positions(app).edit().putLong("film", 123_456_789_012L).commit()
        app.getSharedPreferences("prehravac", 0).edit().putFloat("velikost_titulku", 1.3f).commit()
        cleanStations()
        Stations.add(app, listOf(Station("a", "Volná", "http://x/a.m3u8"), Station("b", "Placená", "http://x/live/jan/heslo/1.m3u8")))
        val text = Backup.dump(app, secrets = false).toString()
        listOf("tajnytoken", "tajneheslo", "uzivatel1", "Placená", "Něco", st.pinHash, st.deviceUuid).forEach { assertFalse("v záloze je $it", text.contains(it)) }
        // Smazat a obnovit.
        FavTitles.save(app, emptyList()); FavTitles.save(kids, emptyList()); cleanStations()
        Profile.positions(app).edit().clear().commit(); app.getSharedPreferences("prehravac", 0).edit().clear().commit()
        Backup.restore(app, text, secrets = false)
        assertEquals(listOf("Maják"), FavTitles.read(app).map { it.title })
        assertEquals(listOf("Krtek"), FavTitles.read(kids).map { it.title })
        assertEquals(123_456_789_012L, Profile.positions(app).getLong("film", 0))
        assertEquals(1.3f, app.getSharedPreferences("prehravac", 0).getFloat("velikost_titulku", 0f))
        assertEquals(listOf("Volná"), Stations.own(app).map { it.name })
        assertEquals("tajnytoken", st.token) // přihlášení na zařízení obnova nesmaže
        listOf("", "{}", "neco", "{\"app\":\"PvS Cinema\",\"format\":9}").forEach { t -> assertTrue(runCatching { Backup.restore(app, t, false) }.exceptionOrNull() is BackupException) }
        cleanStations(); st.setDiskPass("d1", null)
    }

    /** Nová appka převezme všechno, i kód zařízení, na který je schválený přístup. */
    @Test fun prevzetiVseho() {
        val st = Storage(app)
        st.saveLogin("pavel", "token1"); st.setDiskPass("d1", "heslo1")
        val code = Access.deviceCode(app)
        val text = Backup.dump(app, secrets = true).toString()
        st.saveLogin("", ""); st.setDiskPass("d1", null)
        android.provider.Settings.Secure.putString(app.contentResolver, android.provider.Settings.Secure.ANDROID_ID, "jinezarizeni")
        assertTrue(Access.deviceCode(app) != code)
        Backup.restore(app, text, secrets = true)
        assertEquals(Triple("pavel", "token1", "heslo1"), Triple(st.username, st.token, st.diskPass("d1")))
        assertEquals(code, Access.deviceCode(app))
        // Obyčejná záloha kód ani hesla nepřepíše, i kdyby v ní byly.
        Backup.restore(app, text.replace(code, "0000-0000").replace("token1", "podvrh"), secrets = false)
        assertEquals(code to "token1", Access.deviceCode(app) to st.token)
        assertFalse(Move.waiting(app) || Move.left(app) || Move.oldIsUseless(app))
        app.getSharedPreferences("pristup", 0).edit().clear().commit(); st.setDiskPass("d1", null)
    }

    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun zalohaTelefon() = stranka("y-zaloha", Page.ZALOHA)
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun prestehovanoTv() = tvShot("z1-prestehovano-tv", emptyList()) { MovedScreen() }

    // ---------- televizní stanice ----------
    @Test fun seznamStanic() {
        val l = Stations.parse("\uFEFF#EXTM3U x-tvg-url=\"x\"\n#EXTINF:-1 tvg-id=\"a\" tvg-logo=\"http://l/a.png\" group-title=\"Zprávy, sport\",Stanice, první\n#EXTVLCOPT:http-user-agent=Neco/1\nhttp://tv.cz/a.m3u8\n" +
            "#EXTINF:-1,Druhá\nhttps://tv.cz/b|User-Agent=Prohlížeč%2F2&Referer=https://tv.cz/\n#EXTINF:-1,Třetí\nudp://239.1.1.1:1234\n#EXTINF:-1,Relativní\nc/live.m3u8\n" +
            "#KODIPROP:inputstream.adaptive.license_type=com.widevine.alpha\n#EXTINF:-1,Zamčená\nhttps://tv.cz/d.mpd\n", "https://seznam.cz/tv/list.m3u")
        assertEquals(listOf("Stanice, první", "Druhá", "Relativní"), l.map { it.name })
        assertEquals("Zprávy, sport", l[0].group)
        assertEquals("http://l/a.png", l[0].logo)
        assertEquals("Neco/1", l[0].ua)
        assertEquals("https://tv.cz/b", l[1].url)
        assertEquals("Prohlížeč/2" to "https://tv.cz/", l[1].ua to l[1].ref)
        assertEquals("https://seznam.cz/tv/c/live.m3u8", l[2].url)
        assertEquals(l[0], Station.of(l[0].json().toString()))
        assertTrue(Station.of("") == null && Station.of(null as String?) == null)
    }

    private class Web(val answer: (String) -> Pair<Int, String>) : java.io.Closeable {
        private val s = java.net.ServerSocket(0, 20, java.net.InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${s.localPort}"
        init {
            kotlin.concurrent.thread(isDaemon = true) {
                while (!s.isClosed) try {
                    s.accept().use { c ->
                        val r = c.getInputStream().bufferedReader()
                        val path = r.readLine().orEmpty().split(' ').getOrElse(1) { "" }
                        while (!r.readLine().isNullOrEmpty()) { /* hlavičky */ }
                        val (code, body) = answer(path)
                        val b = body.toByteArray()
                        c.getOutputStream().apply { write("HTTP/1.1 $code X\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
                    }
                } catch (e: java.io.IOException) { /* konec */ }
            }
        }
        override fun close() = s.close()
    }

    @Test fun ucetIptv() {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        Web { p ->
            asked += p
            when {
                p.startsWith("/get.php") -> 200 to "#EXTM3U\n#EXTINF:-1,Film\nhttp://x/movie/1.mkv\n"
                p.startsWith("/jedna.m3u8") -> 200 to "#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6,\na.ts\n"
                p.startsWith("/web") -> 200 to "<!DOCTYPE html><html></html>"
                !p.startsWith("/player_api.php") -> 404 to ""
                "username=jan%20n&password=he%26slo" !in p -> 200 to """{"user_info":{"auth":0}}"""
                "get_live_categories" in p -> 200 to """[{"category_id":"7","category_name":"České"}]"""
                "get_live_streams" in p -> 200 to """[{"name":"Prvni","stream_id":11,"stream_icon":null,"category_id":"7"},{"name":"Druha","stream_id":12,"stream_icon":"http://l/2.png","category_id":"9"}]"""
                else -> 200 to """{"user_info":{"auth":1,"status":"Active","allowed_output_formats":["ts","m3u8"]}}"""
            }
        }.use { w ->
            val l = Stations.iptv(w.base + "/", "jan n", "he&slo")
            assertEquals(listOf("Prvni" to "České", "Druha" to ""), l.map { it.name to it.group })
            assertEquals(w.base + "/live/jan%20n/he%26slo/11.m3u8", l[0].url)
            assertEquals("Špatné jméno nebo heslo.", runCatching { Stations.iptv(w.base, "jan", "x") }.exceptionOrNull()?.message)
            // Celý odkaz od poskytovatele: jen živé stanice, bez filmů.
            assertEquals(l.map { it.url }, Stations.load("${w.base}/get.php?username=jan%20n&password=he%26slo&type=m3u_plus", "").map { it.url })
            assertTrue(asked.none { it.startsWith("/get.php") })
            assertEquals(listOf("Moje"), Stations.load(w.base + "/jedna.m3u8", "Moje").map { it.name })
            assertTrue(runCatching { Stations.load(w.base + "/web", "") }.exceptionOrNull()?.message.orEmpty().contains("webová stránka"))
            assertTrue(runCatching { Stations.load(w.base + "/nic", "") }.exceptionOrNull() is StationException)
            // Heslo z adresy se neukládá čitelně.
            Stations.add(app, l)
            assertFalse(app.getSharedPreferences("stanice", 0).all.toString().contains("he%26slo"))
            l.forEach { Stations.remove(app, it) }
            assertTrue(Stations.own(app).isEmpty())
        }
    }

    private fun cleanStations() { app.getSharedPreferences("stanice", 0).edit().clear().commit(); Stations.own(app).forEach { Stations.remove(app, it) } }

    @Test fun stanicePravidla() {
        cleanStations()
        val a = Station(Stations.idOf("http://x/1"), "Moje", "http://x/1", own = true)
        Stations.add(app, listOf(a)); Stations.add(app, listOf(a))
        assertEquals(Stations.BUILT_IN.size + 1, Stations.list(app).size)
        Stations.toggleFavorite(app, a)
        assertEquals("Moje", Stations.list(app).first().name)
        val b = Station(Stations.idOf("http://x/2"), "Moje 2", "http://x/2")
        Stations.replace(app, a, b)
        assertEquals("Moje 2", Stations.list(app).first().name)
        Stations.remove(app, Stations.BUILT_IN[0])
        assertTrue(Stations.list(app).none { it.id == "ct1" })
        assertEquals("ČT24", Stations.byName(app, "ČT 24")?.name)
        assertEquals("Óčko", Stations.byName(app, "očko")?.name)
        assertEquals(null, Stations.byName(app, "Matrix"))
        // Přenos do televize: její vlastní stanice zůstanou.
        val box = Disks.Seal.closeText(Disks.Seal.key(), Stations.export(app))
        cleanStations()
        Stations.add(app, listOf(a))
        Stations.import(app, Disks.Seal.openText(box))
        assertEquals(setOf("Moje", "Moje 2"), Stations.own(app).map { it.name }.toSet())
        assertTrue(Stations.list(app).none { it.id == "ct1" })
        Stations.showHidden(app)
        assertTrue(Stations.list(app).any { it.id == "ct1" })
        cleanStations()
    }

    private fun program(): Map<String, OnAir> {
        val now = System.currentTimeMillis()
        val m = Stations.parseOnAir("""{"data":{"liveBroadcastFind":[{"id":"CH_1","current":{"title":"Vánoční pohádka","previewImage":null,"startsAt":"2026-12-25T07:07:00.000Z","endsAt":"2026-12-25T08:36:53.000Z"},"next":{"title":"Zprávy"}},{"id":"CH_6","current":null,"next":null}]}}""")
        assertEquals(1, m.size)
        assertEquals("Vánoční pohádka" to 5_393_000L, m.getValue("ct:CH_1").let { it.title to it.end - it.start })
        return mapOf("ct:CH_1" to m.getValue("ct:CH_1").copy(start = now - 1_800_000, end = now + 3_600_000), "ct:CH_24" to OnAir("Studio s velmi dlouhým názvem pořadu, který se nevejde", "", now - 60_000, now + 600_000, "Počasí"))
    }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun staniceTelefon() { val p = program(); shot("v-stanice-telefon") { StationsScreen(p) } }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun staniceTv() { val p = program(); tvShot("w-stanice-tv", listOf(20, 22)) { StationsScreen(p) } }
    /** Bez okna: textové pole v dialogu se v tomhle testovacím prostředí nikdy neustálí. */
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun staniceUcet() {
        shot("x-stanice-pridat") { AddStationDialog(null, bare = true) {} }
        rule.onNodeWithText("Vybrat soubor .m3u").assertExists()
        rule.onNodeWithText("Účet IPTV").performClick()
        rule.waitForIdle()
        listOf("Server", "Jméno", "Heslo").forEach { rule.onNodeWithText(it).assertExists() }
        rule.onNodeWithText("Vybrat soubor .m3u").assertDoesNotExist()
    }

    // ---------- čeština u dětí ----------
    private fun audio(vararg l: String) = FileInfo(1000, 1280, 720, "H264", l.map { AudioTrack("AAC", 2, it) }, true)

    @Test fun cestinaSkupiny() {
        val cz = czechTitle(listOf("Štěněcí hlídka", "Puppy Watch"))
        assertEquals("steneci hlidka", cz)
        assertEquals(null, czechTitle(listOf("Krtek", "Krtek")))
        assertEquals(null, czechTitle(listOf("Detective", "名探偵")))
        fun g(n: String, i: FileInfo? = null) = Version(Item.of(file(n, n)), i, cz).group
        assertEquals("Nejspíš CZ", g("Steneci.hlidka.S01E02.1080p.WEB-DL.x264.mkv"))
        assertEquals("CZ dabing", g("Puppy.Watch.S01E02.mkv", audio("cze", "eng")))
        assertEquals("Nejspíš CZ", g("Štěněcí hlídka S01E02.mkv", audio("und")))
        assertEquals("EN", g("Štěněcí hlídka S01E02.mkv", audio("eng")))
        assertEquals("EN", g("Puppy.Watch.S01E02.1080p.WEB-DL.mkv"))
        assertEquals(null, czechNote(listOf("EN", "CZ dabing")))
        assertEquals("Český dabing jsem nenašel, je to jen s českými titulky a anglicky.", czechNote(listOf("EN", "CZ titulky", "EN")))
        assertEquals("Český dabing jsem nenašel, je to jen anglicky.", czechNote(listOf("EN")))
        assertTrue(listOf("CZ dabing 5.1", "Český", "Czech", "ČEŠTINA").all { NameParser.saysCz(it) } && listOf("Process", "English", "").none { NameParser.saysCz(it) })
    }

    /** Hrálo to anglicky; další díl je na Webshare i česky, jen pod českým názvem. */
    @Test fun dalsiDilDetemCesky() {
        val web = listOf("Puppy.Watch.S01E02.1080p.EN.mkv", "Steneci hlidka S01E02 CZ dabing 720p.mkv", "Puppy Watch S01E03 1080p EN.mkv", "Puppy Watch S01E03 720p.mkv").map { file(it, it) }
        val search = { q: String, o: Int -> if (o > 0) emptyList() else web.filter { f -> normTitle(q).split(' ').all { it in normTitle(f.name) } } }
        val both = listOf("Štěněcí hlídka", "Puppy Watch")
        val now = "Puppy.Watch.S01E01.1080p.EN.mkv"
        assertEquals("Steneci hlidka S01E02 CZ dabing 720p.mkv", NextEpisode.find(search, both, now, false, true) { null }?.f?.name)
        assertEquals("Puppy.Watch.S01E02.1080p.EN.mkv", NextEpisode.find(search, listOf("Puppy Watch"), now, false, false) { null }?.f?.name)
        // Čeština jen ve zvuku souboru, v názvu nic.
        assertEquals("Puppy Watch S01E03 720p.mkv", NextEpisode.find(search, both, "Puppy.Watch.S01E02.EN.mkv", false, true) { if ("720p" in it.f.name) audio("cze") else audio("eng") }?.f?.name)
    }

    /** U dětí je vidět výběr verzí a odpověď, jestli je to česky. */
    private fun detiVyber(names: List<String>, checked: Int, onPlay: (Item, Boolean) -> Unit = { _, _ -> }): @Composable () -> Unit {
        val v = kidsVm()
        val l = names.map { Version(Item.of(file(it, it)), null) }
        return { MoviePage(v, "Kouzelný les", TmdbItem(9, "movie", "Kouzelný les", "Magic Forest", "2024", "Pohádka o lese.", "", "", 7.8, 900, emptyList()), false, null, l, null, checked, 3, null, FavTitle(false, "Kouzelný les", "Kouzelný les"), {}, onPlay, {}) }
    }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun detiVyberTelefon() {
        val c = detiVyber(listOf("Magic.Forest.2024.1080p.EN.mkv", "Magic.Forest.2024.720p.EN.mkv"), 3)
        shot("t-deti-vyber") { c() }
        rule.onNodeWithText("Český dabing jsem nenašel, je to jen anglicky.").assertExists()
        rule.onNodeWithText("Vybrat verzi (2)").assertExists()
    }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun detiVyberTv() {
        val c = detiVyber(listOf("Kouzelny.les.2024.1080p.CZ.dabing.mkv", "Kouzelny.les.2024.720p.CZ.dabing.mkv", "Magic.Forest.2024.1080p.EN.mkv"), 0)
        tvShot("u-deti-vyber-tv", listOf(22)) { c() }
        rule.onNodeWithText("Pustit").assertExists()
    }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun detiCekaNaCestinu() {
        var hraje = false
        val c = detiVyber(listOf("Magic.Forest.2024.1080p.EN.mkv"), 0) { _, _ -> hraje = true }
        rule.setContent { AppTheme(2, false) { c() } }
        rule.onNodeWithText("Hledám češtinu…").performClick()
        rule.waitForIdle()
        assertFalse(hraje)
    }

    // ---------- disky v síti ----------
    private class Sftp(root: File, key: String = "klic1", port: Int = 0) {
        private val p = ProcessBuilder("java", "-Dfile.encoding=UTF-8", "-Dsun.jnu.encoding=UTF-8", "-cp", System.getProperty("sftp.cp"), "src/test/sftp/SftpServer.java", root.path, File(root.parentFile, key).path, "$port")
            .apply { environment()["LC_ALL"] = "C.UTF-8" }.start()
        val port = p.inputStream.bufferedReader().readLine().orEmpty().removePrefix("PORT ").toInt()
        fun stop() { p.destroyForcibly(); p.waitFor() }
    }

    @Test fun diskVSiti() {
        val root = java.nio.file.Files.createTempDirectory("disk").toFile().let { File(it, "data").apply { mkdirs() } }
        val movie = ByteArray(3_000_000) { (it * 31 % 253).toByte() }
        File(root, "Filmy").mkdirs()
        val name = "Zlatovláska [1973] co? * 100%.mkv"
        File(root, "Filmy/$name").writeBytes(movie)
        File(root, "Filmy/${name.removeSuffix("mkv")}cs.srt").writeText("titulky")
        File(root, "Filmy/.skryte").writeText("x")
        var srv = Sftp(root)
        try {
            val d = Disk("NAS", "127.0.0.1", srv.port, "pavel", "tajne", "Filmy")
            // Špatné heslo se pozná a heslo není v žádném výpisu.
            val bad = runCatching { Disks.home(app, d.copy(pass = "x")) }.exceptionOrNull()
            assertEquals("Špatné jméno nebo heslo.", bad?.message)
            assertFalse(d.toString().contains("tajne"))
            Disks.save(app, d)
            assertFalse(app.getSharedPreferences("disky", 0).all.toString().contains("tajne"))
            val saved = Disks.find(app, d.id)!!
            assertEquals("tajne", saved.pass)
            assertEquals("/Filmy", Disks.home(app, saved))
            val files = Disks.files(app, saved, "/Filmy")
            assertEquals(2, files.size)
            val f = files.first { it.name == name }
            assertEquals(1, Disks.subtitles(files, name).size)
            // Adresa se zvláštními znaky a čtení z libovolného místa, jak to dělá přehrávač.
            val url = Disks.url(saved, f.path)
            assertEquals(d.id to "/Filmy/$name", Disks.parse(url))
            for ((pos, len) in listOf(0L to -1L, 2_345_678L to -1L, 1_000_000L to 5000L)) {
                val src = DiskDataSource(app)
                val n = src.open(androidx.media3.datasource.DataSpec.Builder().setUri(url).setPosition(pos).setLength(len).build())
                assertEquals(if (len < 0) movie.size - pos else len, n)
                val out = java.io.ByteArrayOutputStream()
                val b = ByteArray(65536)
                while (true) { val r = src.read(b, 0, b.size); if (r < 0) break; out.write(b, 0, r) }
                src.close()
                assertTrue(out.toByteArray().contentEquals(movie.copyOfRange(pos.toInt(), (pos + n).toInt())))
            }
            // Zavření uprostřed čtení nesmí rozbít společné spojení.
            DiskDataSource(app).apply { open(androidx.media3.datasource.DataSpec(android.net.Uri.parse(url))); read(ByteArray(1000), 0, 1000); close() }
            Disks.mkdir(app, saved, "/Filmy", "Nová složka")
            assertTrue(runCatching { Disks.delete(app, saved, DiskFile("Filmy", "/Filmy", true, 0, 0)) }.exceptionOrNull()?.message.orEmpty().contains("není prázdná"))
            Disks.rename(app, saved, f, "Zlatovláska.mkv")
            assertTrue(File(root, "Filmy/Zlatovláska.mkv").exists())
            assertTrue(runCatching { DiskDataSource(app).open(androidx.media3.datasource.DataSpec(android.net.Uri.parse(url))) }.exceptionOrNull() is androidx.media3.datasource.DataSourceException)
            Disks.delete(app, saved, DiskFile("Nová složka", "/Filmy/Nová složka", true, 0, 0))
            assertFalse(File(root, "Filmy/Nová složka").exists())
            // Restart disku: spojení se samo obnoví. Jiný klíč: odmítne se, dokud ho nepotvrdím.
            val port = srv.port
            srv.stop(); srv = Sftp(root, port = port)
            assertEquals("/Filmy", Disks.home(app, saved))
            srv.stop(); srv = Sftp(root, "klic2", port)
            Disks.disconnect(saved.id)
            assertTrue((runCatching { Disks.home(app, saved) }.exceptionOrNull() as DiskException).changedKey)
            Disks.trustAgain(app, saved)
            assertEquals("/Filmy", Disks.home(app, saved))
        } finally { srv.stop() }
    }

    @Test fun diskDalsiDilAPrenos() {
        fun f(n: String) = DiskFile(n, "/s/$n", false, 500L shl 20, 0)
        val eps = listOf(f("Vlak S01E02.mkv"), f("Vlak S01E10.mkv"), f("Vlak S02E01.mkv"), f("Vlak S01E03.srt"))
        assertEquals("Vlak S01E10.mkv", Disks.next(eps, "Vlak S01E02.mkv")?.name)
        assertEquals("Vlak S02E01.mkv", Disks.next(eps, "Vlak S01E10.mkv")?.name)
        assertEquals("06 Krtek.avi", Disks.next(listOf(f("05 Krtek.avi"), f("06 Krtek.avi")), "05 Krtek.avi")?.name)
        assertEquals(null, Disks.next(listOf(f("Majak.mkv"), f("Zamek.mkv")), "Majak.mkv"))
        assertEquals(listOf("2 b", "10 a"), sortDisk(listOf(f("10 a"), f("2 b")), "name").map { it.name })
        // Do televize jde disk zašifrovaný.
        val d = Disk("NAS", "192.168.1.20", 22, "pavel", "tajne", "")
        val box = Disks.Seal.close(Disks.Seal.key(), listOf(d))
        assertFalse(box.toString().contains("tajne") || box.toString().contains("192.168"))
        assertEquals(listOf(d), Disks.Seal.open(box))
        assertEquals("sftp://${d.id}/a", kotlinx.coroutines.runBlocking { WebshareApi("", "x").fileLink("sftp://${d.id}/a") })
    }

    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun diskyTelefon() {
        val v = vm()
        Disks.save(app, Disk("NAS doma", "192.168.1.20", 22, "pavel", "x", "/srv/filmy"))
        shot("s-disky") { DisksScreen(v) {} }
    }

    // ---------- nahrávání ----------
    /** Napodobený server podle API Webshare: nový soubor bez identu, navázat jde jen s identem z první části. */
    private class FakeUpload(val failOn: Set<Int> = emptySet(), val mode: String = "") : okhttp3.mockwebserver.Dispatcher() {
        val files = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
        val seen = java.util.Collections.synchronizedList(ArrayList<String>())
        var fields = mapOf<String, String>()
        private fun ok(s: String) = okhttp3.mockwebserver.MockResponse().setBody(s)
        override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
            val r = okhttp3.MultipartReader(request.body, request.getHeader("Content-Type")!!.substringAfter("boundary="))
            val f = LinkedHashMap<String, String>()
            var part = ByteArray(0)
            while (true) {
                val p = r.nextPart() ?: break
                val n = Regex("name=\"([^\"]+)\"").find(p.headers["Content-Disposition"]!!)!!.groupValues[1]
                if (n == "file") part = p.body.readByteArray() else f[n] = p.body.readUtf8()
            }
            fields = f
            seen.add("${f["offset"]}/${f["ident"]}/${part.size}")
            if (mode == "plno") return ok("{\"error\":{\"code\":103,\"message\":\"Nedostatek místa\"}}")
            val lost = seen.size in failOn
            if (lost && mode != "ztracena-odpoved") return okhttp3.mockwebserver.MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            val off = f["offset"]?.toInt() ?: 0
            if (mode == "bez-casti" && part.size < f["total"]!!.toInt()) return ok("{\"result\":null}")
            val id = f["ident"] ?: "f${files.size + 1}"
            files[id] = if (mode == "prepisuje") part else (files[id] ?: ByteArray(0)).copyOf(off) + part
            if (lost) return okhttp3.mockwebserver.MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            return ok("{\"jsonrpc\":\"2.0\",\"result\":null,\"ident\":\"$id\"}")
        }
    }

    private fun upload(fake: FakeUpload, file: ByteArray, from: Long = 0, ident: String = "", whole: Boolean = false, log: MutableList<String> = ArrayList(), done: MutableList<Long> = ArrayList()): Result<String> {
        val s = okhttp3.mockwebserver.MockWebServer().apply { dispatcher = fake; start() }
        try {
            val u = Upload("1", "x", "Zlatovláska (1973) č+.mkv", "/zlatovláska", true, file.size.toLong(), from, ident = ident, whole = whole)
            return runCatching {
                kotlinx.coroutines.runBlocking {
                    Uploader(s.url("/api/upload/index.php").toString(), "TOKEN", 1000, { fake.files[it]?.size?.toLong() }, { log.add(it) }, { 1 })
                        .send(u, { at -> file.inputStream().apply { skip(at) } }, { }, { n, _ -> done.add(n) })
                }
            }
        } finally { s.shutdown() }
    }

    @Test fun nahravaniPoCastech() {
        val file = ByteArray(3500) { (it % 251).toByte() }
        // Každá další část nese ident z první; po výpadku se opakuje jen ta jedna.
        val f = FakeUpload(setOf(2))
        val done = ArrayList<Long>()
        assertEquals("f1", upload(f, file, done = done).getOrThrow())
        assertTrue(file.contentEquals(f.files["f1"]!!))
        assertEquals(listOf("0/null/1000", "1000/f1/1000", "1000/f1/1000", "2000/f1/1000", "3000/f1/500"), f.seen.toList())
        assertEquals(listOf(1000L, 2000L, 3000L, 3500L), done)
        assertEquals("3500", f.fields["total"])
        assertEquals("1", f.fields["private"])
        assertEquals("/zlatovláska/", java.net.URLDecoder.decode(f.fields["folder"], "UTF-8"))
        assertEquals("Zlatovláska (1973) č+.mkv", java.net.URLDecoder.decode(f.fields["name"], "UTF-8"))
        // Část dorazila, ztratila se jen odpověď: neposílá se znovu.
        val z = FakeUpload(setOf(2), "ztracena-odpoved")
        upload(z, file).getOrThrow()
        assertEquals(4, z.seen.size)
        assertTrue(file.contentEquals(z.files["f1"]!!))
        // Po ukončení appky se naváže; bez identu se musí začít od začátku.
        val g = FakeUpload().apply { files["f1"] = file.copyOf(2000) }
        assertEquals("f1", upload(g, file, from = 2000, ident = "f1").getOrThrow())
        assertTrue(file.contentEquals(g.files["f1"]!!))
        assertEquals("0/null/1000", FakeUpload().also { upload(it, file, from = 2000).getOrThrow() }.seen[0])
    }

    @Test fun nahravaniZaloha() {
        val file = ByteArray(3500) { (it % 251).toByte() }
        // Server části neumí nebo je přepisuje: pozná se to hned, ne až po celém filmu.
        val a = FakeUpload(mode = "bez-casti")
        assertTrue(upload(a, file).exceptionOrNull() is Uploader.NeedWhole)
        assertEquals(1, a.seen.size)
        val b = FakeUpload(mode = "prepisuje")
        val e = upload(b, file).exceptionOrNull() as Uploader.NeedWhole
        assertEquals(2, b.seen.size)
        assertEquals(listOf("f1"), e.idents)
        // Druhý způsob: celý soubor najednou bez pozice.
        val c = FakeUpload(mode = "bez-casti")
        assertEquals("f1", upload(c, file, whole = true).getOrThrow())
        assertEquals(listOf("null/null/3500"), c.seen.toList())
        assertTrue(file.contentEquals(c.files["f1"]!!))
        // Důvod odmítnutí se ukáže a v záznamu není přihlašovací klíč.
        val log = ArrayList<String>()
        assertEquals("Nedostatek místa", upload(FakeUpload(mode = "plno"), file, log = log).exceptionOrNull()?.message)
        assertTrue(log.any { "Nedostatek místa" in it } && log.none { "TOKEN" in it })
        assertEquals("37 % · 4 MB/s · zbývá 3 min", uploadLine(370L shl 20, 1000L shl 20, 4L shl 20))
    }

    @Test fun frontaNahravani() {
        val u = Upload("a", "content://x", "Film.mkv", "/", true, 100, 40, Upload.State.RUNNING, "")
        app.getSharedPreferences("nahravani", 0).edit().putString("fronta", "[{\"id\":\"a\",\"uri\":\"content://x\",\"name\":\"Film.mkv\",\"folder\":\"/\",\"private\":true,\"size\":100,\"sent\":40,\"state\":\"RUNNING\",\"msg\":\"\"}]").commit()
        Uploads::class.java.getDeclaredField("cache").apply { isAccessible = true }.set(Uploads, null)
        assertEquals(listOf(u), Uploads.read(app))
        assertTrue(Uploads.read(app)[0].active)
    }

    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun detiHledani() {
        val v = kidsVm()
        v.kidsQuery = "krtek"
        v.kidsFound.addAll(v.kidTales)
        v.tab = TAB_SEARCH
        shot("q-deti-hledat") { KidsApp(v, {}, {}, {}) }
        assertTrue(forKids(TmdbItem(1, "tv", "a", "a", "", "", "", "", 0.0, 0, listOf("Animovaný", "Pro děti"))))
        assertFalse(forKids(TmdbItem(1, "tv", "a", "a", "", "", "", "", 0.0, 0, listOf("Animovaný", "Komedie"))))
    }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun detiOblibeneTv() { val v = kidsVm(); v.tab = TAB_MOJE; tvShot("r-deti-oblibene", emptyList()) { KidsApp(v, {}, {}, {}) } }

    @Test fun cestyASlozky() {
        assertEquals("/Filmy/CZ", WsPath.join("/Filmy", "CZ"))
        assertEquals("/CZ", WsPath.join("/", "CZ"))
        assertEquals("/Filmy", WsPath.parent("/Filmy/CZ/"))
        assertEquals("/", WsPath.parent("/Filmy"))
        assertEquals(null, WsPath.nameProblem("Pohádky 2026", listOf("Filmy")))
        assertTrue(WsPath.nameProblem("a/b", emptyList()) != null && WsPath.nameProblem("filmy", listOf("Filmy")) != null)
        // Do stejné složky ani do sebe sama; do druhého stromu (soukromé → veřejné) ano.
        assertTrue(WsPath.moveProblem("/A", true, true, "/A/B", true) != null)
        assertTrue(WsPath.moveProblem("/A/x.mkv", false, true, "/A", true) != null)
        assertEquals(null, WsPath.moveProblem("/A", true, true, "/AB", true))
        assertEquals(null, WsPath.moveProblem("/A/x.mkv", false, true, "/A", false))
    }

    private fun <T> set(v: MainViewModel, name: String, value: T) = MainViewModel::class.java.declaredMethods
        .first { it.name.startsWith("set" + name.replaceFirstChar { c -> c.uppercase() }) }.apply { isAccessible = true }.invoke(v, value)
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun souboryTelefon() {
        val v = vm()
        set(v, "myListing", MyListing(listOf(WsFolder("d1", "Filmy", "/Filmy"), WsFolder("d2", "Fotky z dovolené", "/Fotky")), listOf(file("s1", "Majak 2019 CZ dabing 1080p.mkv"), WsFile("s2", "Zaloha.zip", "zip", 30_000_000, ""), WsFile("s3", "Pisnicka.mp3", "mp3", 5_000_000, ""))))
        shot("n-soubory") { MyFilesScreen(v) {} }
    }

    @Test fun vkusARady() {
        assertEquals(listOf(35, 16), Shelves.taste(listOf(listOf(35), listOf(16, 35), listOf(16))).take(2))
        val r = Shelves.build(listOf(Shelves.Seed("tv", 1, "Vlak"), Shelves.Seed("movie", 2, "Maják")), listOf(18), listOf(80), 12)
        assertEquals(listOf("Líbilo se ti Vlak?", "Líbilo se ti Maják?", "Tvůj žánr: Drama", "Seriály pro tebe: Krimi", "Vánoční filmy"), r.take(5).map { it.title })
        assertTrue(r.size >= 15)
        assertEquals(r.size, r.map { it.id }.toSet().size)
        assertTrue(Shelves.build(emptyList(), emptyList(), emptyList(), 6).none { it.id == "vanoce" || it.id.startsWith("dop:") })
    }
    private fun shelfVm() = vm().apply {
        listOf("Líbilo se ti Noční vlak?", "Tvůj žánr: Drama", "České a slovenské filmy").forEachIndexed { i, n ->
            shelves.add(Shelf("x$i", n) { emptyList() }.apply { if (i < 2) { state = 2; items.addAll((1..8).map { TmdbItem(100 * i + it, "movie", "Film $it", "Film $it", "2024", "", "", "", 7.0, 9, emptyList()) }) } else state = 1 })
        }
    }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun radyTv() { val v = shelfVm(); tvShot("o-rady-tv", listOf(20, 20, 20, 20, 20, 20)) { Home(v) } }

    @Test fun hlidaniTitulu() {
        fun f(n: String) = WsFile(n, n, "mkv", 900L * 1024 * 1024, "")
        val files = ArrayList(listOf(f("Vlak S02E03 CZ.mkv"), f("Vlak S02E04 EN.mkv")))
        val search = { q: String, _: Int, _: Int ->
            val r = files.filter { x -> normTitle(q).split(' ').all { it in normTitle(x.name) } }
            SearchResult(r.size, r)
        }
        Hlidac.save(app, listOf(FavTitle(false, "Majak", "Majak", 1, year = "2019")))
        FavTitles.save(app, listOf(FavTitle(true, "Vlak", "Vlak", null)))
        // Poprvé nic nehlásí, jen si zapamatuje stav.
        assertTrue(Hlidac.check(app, search, null).isEmpty())
        assertTrue(Hlidac.check(app, search, null).isEmpty())
        files += f("Vlak S03E01 CZ titulky.mkv"); files += f("Majak 2019 CZ.mkv")
        val n = Hlidac.check(app, search, null)
        assertEquals(listOf("Majak" to "Je na Webshare", "Vlak" to "3. série, 1. díl, s českými titulky"), n.map { it.title.title to it.text })
        assertTrue(Hlidac.read(app).isEmpty())
        assertEquals(2, Hlidac.news(app).size)
        assertTrue(Hlidac.check(app, search, null).isEmpty())
    }

    @Test fun zachranaPrehravani() {
        assertEquals(Rescue.Step.RETRY, Rescue.next(2001, 0, false)) // síť
        assertEquals(Rescue.Step.FRESH, Rescue.next(2001, 2, false))
        assertEquals(Rescue.Step.FRESH, Rescue.next(2004, 0, false)) // odmítnutý odkaz
        assertEquals(Rescue.Step.OTHER, Rescue.next(2004, 0, true))
        assertEquals(Rescue.Step.OTHER, Rescue.next(4003, 0, false)) // dekodér
        fun f(n: String, mb: Long = 900) = WsFile(n, n, "mkv", mb * 1024 * 1024, "")
        val all = listOf(f("Vlak S01E02 EN 1080p.mkv"), f("Vlak S01E02 CZ 1080p x265.mkv", 1200), f("Vlak S01E02 CZ 720p.mkv"), f("Vlak S01E03 CZ 1080p.mkv"), f("Jiny vlak S01E02 CZ.mkv"), f("Vlak S01E02 CZ 1080p.mkv"))
        val search = { _: String, _: Int, _: Int -> SearchResult(all.size, all) }
        val from = Item.of(all[5])
        assertEquals(listOf("Vlak S01E02 CZ 1080p x265.mkv", "Vlak S01E02 CZ 720p.mkv", "Vlak S01E02 EN 1080p.mkv"), Rescue.others(search, from, setOf(from.f.ident), false).map { it.f.name })
        // Když soubor neumí dekodér, přednost má méně náročná verze.
        assertEquals("Vlak S01E02 CZ 720p.mkv", Rescue.others(search, from, setOf(from.f.ident), false, easier = true).first().f.name)
        val m = listOf(f("Majak 2019 CZ.mkv"), f("Majak 2019 CZ 720p.avi"), f("Majak 2003 CZ.mkv"))
        assertEquals(listOf("Majak 2019 CZ 720p.avi"), Rescue.others({ _, _, _ -> SearchResult(3, m) }, Item.of(m[0]), setOf(m[0].ident), false).map { it.f.name })
    }

    /** Nabídnou se jen série, které existují, a to bez zbytečných dotazů. */
    @Test fun jenDostupneSerie() = kotlinx.coroutines.runBlocking {
        fun f(n: String) = WsFile(n, n, "mkv", 300L * 1024 * 1024, "")
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val junk = (1..100).map { f("Jiny.serial.S01E$it.mkv") }
        SeriesFinder.testSearch = { q, _ ->
            asked.add(q)
            when (q) {
                "Dlouhy S02" -> SearchResult(1000, (1..8).map { f("Dlouhy.S02E0$it.CZ.mkv") } + junk.take(90))
                "Dlouhy 4x01" -> SearchResult(1000, listOf(f("Dlouhy 4x01 CZ.mkv")) + junk)
                "Dlouhy 4x02" -> SearchResult(1000, listOf(f("Dlouhy 4x02 CZ.mkv")) + junk)
                else -> SearchResult(1000, junk)
            }
        }
        try {
            val v = vm()
            var show = SeriesFinder.Show(777, "Dlouhy", listOf("Dlouhy", "Long"), (1..5).toList(), emptyList())
            show = SeriesFinder.loadSeason(v, show, 1, { listOf(1, 2, 3) }) { show = it }
            assertEquals(listOf("Dlouhy 1x01", "Dlouhy S01", "Long S01"), asked.sorted()) // dotazy běží zároveň, pořadí je náhodné
            assertTrue(1 in show.loaded && show.items.isEmpty() && !show.complete)
            SeriesFinder.checkRest(v, show) { show = it }
            assertTrue(show.complete && !show.partial)
            assertEquals(setOf(2, 4), show.items.mapNotNull { it.episode?.first }.toSet())
            asked.clear()
            show = SeriesFinder.loadSeason(v, show, 2, { (1..10).toList() }) { show = it }
            assertEquals(0, asked.size)
            show = SeriesFinder.loadSeason(v, show, 4, { listOf(1, 2, 3) }) { show = it }
            assertEquals(listOf("Dlouhy 4x02", "Dlouhy 4x03"), asked.sorted())
            assertEquals(setOf(1, 2), show.items.filter { it.episode?.first == 4 }.map { it.episode!!.second }.toSet())
        } finally {
            SeriesFinder.testSearch = null
            SeriesFinder.forget(777)
        }
        Unit
    }

    /** Popis delší než tři řádky, kurzor na druhém tlačítku i v řadě Rozkoukané: název filmu musí zůstat vidět. */
    private fun heroVm() = vm().apply { watching.forEach { art[it.key] = Art(overview = "Dlouhý popis filmu, který se nevejde na tři řádky. ".repeat(12)) } }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun popisTv() { val v = heroVm(); tvShot("h-popis-tv", listOf(20, 20, 19, 22, 22)) { Home(v) }; rule.onNodeWithText("Celý popis").assertExists() }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun popisTvRada() { val v = heroVm(); tvShot("i-popis-rada", listOf(20, 20, 20, 19, 19, 22)) { Home(v) } }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun popisTelefon() { val v = heroVm(); shot("j-popis-telefon") { Home(v) } }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun popisOkno() {
        rule.setContent { AppTheme(2, false) { OverviewDialog("Velký film", "Dlouhý popis. ".repeat(200)) {} } }
        rule.onNodeWithText("Zavřít").assertExists()
    }

    @Test fun nazvyDiluARezim() {
        assertEquals(listOf("1. díl", "2. díl", "3. Odjezd", "4. díl"), listOf(episodeName(1, "1. epizoda"), episodeName(2, "Díl 2"), episodeName(3, "Odjezd"), episodeName(4, "")))
        val p = app.getSharedPreferences("prehravac", Context.MODE_PRIVATE)
        p.edit().clear().putBoolean("dalsi_dil", false).commit()
        assertEquals(NextMode.OFF, NextMode.get(app))
        NextMode.set(app, NextMode.ASK)
        assertEquals(NextMode.ASK, NextMode.get(app))
    }

    @Composable
    private fun Film(v: MainViewModel, onPlay: (Item, Boolean) -> Unit = { _, _ -> }) {
        val i = TmdbItem(9, "movie", "Noční vlak", "Night Train", "2024", "Průvodčí najde v posledním vagonu kufr, který nikomu nepatří. Do další stanice zbývá hodina a vlak nikde nestaví.", "", "", 7.8, 900, listOf("Thriller", "Drama"))
        val l = listOf("Nocni.vlak.2024.1080p.CZ.dabing.mkv", "Nocni.vlak.2024.720p.CZ.dabing.mkv", "Night.Train.2024.2160p.EN.mkv").mapIndexed { n, f -> Version(Item.of(file("v$n", f)), null) }
        MoviePage(v, "Noční vlak", i, false, "Noční vlak", l, null, 3, 3, null, FavTitle(false, "Noční vlak", "Noční vlak"), {}, onPlay, {})
    }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun filmTelefon() { val v = vm(); shot("d-film-telefon") { Film(v) } }
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun filmTv() {
        val v = vm()
        var hraje: String? = null
        // Bez jediné šipky: první OK musí pustit nejlepší verzi, ne oblíbené ani viděno.
        tvShot("e-film-tv", emptyList()) { Film(v) { i, _ -> hraje = i.f.ident } }
        rule.runOnUiThread {
            val d = rule.activity.window.decorView
            d.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, 23))
            d.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, 23))
        }
        rule.waitForIdle()
        assertEquals("v0", hraje)
        assertTrue(FavTitles.read(app).isEmpty() && Watched.raw(app).isEmpty())
    }

    private fun stranka(name: String, p: Page) { val v = vm(); v.accountPage = p; shot(name) { AccountScreen(v) } }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun ucetTelevize() = stranka("a-ucet-televize", Page.TELEVIZE)
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun ucetHistorie() = stranka("b-ucet-historie", Page.HISTORIE)
    @Test @Config(qualifiers = "cs-w960dp-h540dp-land-television-xhdpi") fun ucetTv() { val v = vm(); tvShot("c-ucet-tv", listOf(20, 20)) { AccountScreen(v) } }
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun vsechnyStranky() {
        val v = vm()
        rule.setContent { AppTheme(2, false) { AccountScreen(v) } }
        Page.entries.forEach { p -> rule.runOnUiThread { v.accountPage = p }; rule.waitForIdle() }
    }

    private fun prehravac(name: String) {
        val i = Intent(app, PlayerActivity::class.java).putExtra(PlayerActivity.EXTRA_URL, "http://127.0.0.1:9/x.mkv")
            .putExtra(PlayerActivity.EXTRA_TITLE, "Noční vlak S02E04").putExtra(PlayerActivity.EXTRA_NAME, "Nocni.vlak.S02E04.mkv")
            .putExtra(PlayerActivity.EXTRA_IDENT, "e4")
        val c = Robolectric.buildActivity(PlayerActivity::class.java, i).create().start().resume().visible()
        val a = c.get()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(700))
        val root = a.window.decorView
        views(root).filterIsInstance<androidx.media3.ui.PlayerView>().first().showController()
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(700))
        save(name, draw(root))
        assertTrue(a.findViewById<View>(R.id.pvs_actions) != null)
        c.pause().stop().destroy()
    }

    @Test @Config(qualifiers = "cs-w844dp-h390dp-land-xhdpi") fun prehravacTelefon() = prehravac("7-prehravac")
    @Test @Config(qualifiers = "cs-w390dp-h844dp-xhdpi") fun prehravacVyska() = prehravac("8-prehravac-vyska")

    @Test fun jednaKartaNaSerial() {
        WatchStore.save(app, emptyList())
        fun w(id: String, n: String, t: Long) = Watch(id, n, n, "", "mkv", 1, 60_000, 600_000, t)
        WatchStore.upsert(app, w("a", "Nocni vlak S01E01.mkv", 1))
        WatchStore.upsert(app, w("b", "Nocni vlak S01E02.mkv", 2))
        assertEquals(listOf("b"), WatchStore.list(app).map { it.ident })
        WatchStore.finish(app, w("b", "Nocni vlak S01E02.mkv", 3))
        assertTrue(WatchStore.list(app).single().done)
        WatchStore.finish(app, w("f", "Majak 2019.mkv", 3))
        assertEquals(1, WatchStore.list(app).size)
    }

    @Test fun synchronizace() {
        val prefs = app.getSharedPreferences("synchronizace", Context.MODE_PRIVATE)
        fun wipe() { Watched.replace(app, emptySet()); WatchStore.save(app, emptyList()); FavTitles.save(app, emptyList()); prefs.edit().clear().commit() }
        wipe()
        Watched.replace(app, setOf("e:x|1|1"))
        FavTitles.save(app, listOf(FavTitle(true, "Vlak", "Vlak")))
        val phone = Sync.export(app)
        wipe() // „televize“
        Watched.replace(app, setOf("e:x|1|2"))
        var tv = Sync.merge(app, phone)
        assertEquals(setOf("e:x|1|1", "e:x|1|2"), Watched.raw(app))
        assertEquals(1, FavTitles.read(app).size)
        Thread.sleep(5)
        // smazání se přenese a položka se nevrátí ze staršího stavu
        FavTitles.save(app, emptyList())
        tv = Sync.merge(app, phone)
        assertEquals(0, FavTitles.read(app).size)
        assertFalse(tv.getJSONObject("tit").getJSONObject("tv:vlak|").has("v"))
    }

    @Test fun ikony() {
        for (id in listOf(androidx.media3.ui.R.drawable.exo_styled_controls_play, androidx.media3.ui.R.drawable.exo_styled_controls_pause)) {
            val v = android.util.TypedValue()
            app.resources.getValue(id, v, true)
            println("OVLADAC ikona ${v.string}")
        }
    }

    @Test fun dospeleSeNezapisuje() {
        WatchStore.save(app, emptyList())
        Watched.replace(app, emptySet())
        val s = Storage(app)
        val item = Item.of(file("nevinny", "Letni.video.2020.mkv"))
        s.showAdult = false
        assertFalse(playerIntent(app, item, "x", "x").getBooleanExtra(PlayerActivity.EXTRA_ADULT, true))
        assertTrue(playerIntent(app, Item.of(file("z", "a.mkv").copy(adult = true)), "x", "x").getBooleanExtra(PlayerActivity.EXTRA_ADULT, false))
        s.setPin("1234")
        s.showAdult = true
        assertTrue(playerIntent(app, item, "x", "x").getBooleanExtra(PlayerActivity.EXTRA_ADULT, false))
        s.showAdult = false
        WatchStore.upsert(app, Watch("p", "Some.porn.video.mkv", "x", "", "mkv", 1, 60_000, 600_000, 1))
        WatchStore.finish(app, Watch("p", "Some.porn.S01E01.mkv", "x", "", "mkv", 1, 0, 0, 1))
        Watched.mark(app, "p", "Some.porn.video.mkv")
        assertTrue(WatchStore.list(app).isEmpty() && Watched.raw(app).isEmpty())
    }

    @Test fun zlatovlaska1973() {
        fun f(n: String) = WsFile(n, n, "mkv", 1_500_000_000L, "")
        val asked = ArrayList<String>()
        // Holý název vrátí samé nové filmy, starý se najde až s rokem.
        val search = { q: String, n: Int, _: Int ->
            asked.add(q)
            if (q.endsWith("1973")) SearchResult(2, listOf(f("Zlatovlaska (1973) CZ pohadka.mkv"), f("Zlatovlaska 2025 vs 1973 trailer.mkv")))
            else SearchResult(300, (1..n).map { f("Zlatovlaska.2025.1080p.CZ.v$it.mkv") })
        }
        for (deep in listOf(false, true)) {
            val r = SeriesFinder.movieFiles(search, listOf("Zlatovláska", "Zlatovláska"), "1973", deep)
            assertEquals(listOf("Zlatovlaska (1973) CZ pohadka.mkv"), r.map { it.f.name })
        }
        asked.clear()
        SeriesFinder.movieFiles({ q, _, _ -> asked.add(q); SearchResult(0, emptyList()) }, listOf("Něco"), "2000", true)
        assertEquals(listOf("Něco"), asked)
    }

    @Test fun parovani() {
        Pairing.forgetAll(app)
        val key = "k".repeat(48)
        assertFalse(Pairing.allowed(app, key))
        val code = Pairing.start()!!
        assertFalse(Pairing.finish(app, "x$code", key, "Telefon"))
        assertTrue(Pairing.finish(app, code, key, "Telefon"))
        assertTrue(Pairing.allowed(app, key))
        assertFalse(Pairing.allowed(app, "jiny"))
        assertFalse(Pairing.allowed(app, null))
    }

    @Test fun pin() {
        val s = Storage(app)
        s.pinHash = ""
        s.showAdult = true
        assertFalse(s.showAdult)
        s.setPin("1234")
        s.showAdult = true
        assertTrue(s.showAdult && s.checkPin("1234") && !s.checkPin("4321"))
        s.showAdult = false
        assertFalse(s.showAdult)
    }
}

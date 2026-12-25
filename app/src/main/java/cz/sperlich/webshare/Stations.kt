package cz.sperlich.webshare

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** Televizní stanice. url „ct:CH_1“ = Česká televize, odkaz se vyžádá až při spuštění. */
data class Station(
    val id: String, val name: String, val url: String, val group: String = "", val logo: String = "", val ua: String = "", val ref: String = "", val own: Boolean = false,
) {
    val ident get() = Stations.PREFIX + id

    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("url", url).put("group", group).put("logo", logo).put("ua", ua).put("ref", ref).put("own", own)

    companion object {
        fun of(o: JSONObject) = Station(o.getString("id"), o.getString("name"), o.getString("url"), o.optString("group"), o.optString("logo"), o.optString("ua"), o.optString("ref"), o.optBoolean("own"))
        fun of(json: String?): Station? = try { json?.takeIf { it.isNotEmpty() }?.let { of(JSONObject(it)) } } catch (e: JSONException) { null }
    }
}

/** Co na stanici právě běží. */
data class OnAir(val title: String, val image: String, val start: Long, val end: Long, val next: String)

class StationException(message: String) : Exception(message)

object Stations {
    const val PREFIX = "tv:"
    private const val MAX_LIST = 25L * 1024 * 1024
    private const val AGENT = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36"
    private const val CT = "Česká televize"
    private const val REGION = "Regionální"
    private const val OTHER = "Hudba a ostatní"
    val GROUPS = listOf(CT, REGION, OTHER)

    /** Jen stanice, které svoje vysílání dávají na internet samy, zdarma a bez přihlášení. */
    val BUILT_IN = listOf(
        Station("ct1", "ČT1", "ct:CH_1", CT), Station("ct2", "ČT2", "ct:CH_2", CT), Station("ct24", "ČT24", "ct:CH_24", CT),
        Station("ctsport", "ČT sport", "ct:CH_4", CT), Station("ctd", "ČT :D", "ct:CH_5", CT), Station("ctart", "ČT art", "ct:CH_6", CT),
        Station("polar", "TV Polar", "http://stream.polar.cz:1935/polar/polarlive-1/playlist.m3u8", REGION),
        Station("brno1", "TV Brno 1", "http://stream.polar.cz:1935/tvbrno1/tvbrno1live-1/playlist.m3u8", REGION),
        Station("vctv", "Východočeská TV", "http://stream.polar.cz:1935/vctv/vctvlive-1/playlist.m3u8", REGION),
        Station("plzen", "Plzeň TV", "https://vysilani.zaktv.cz/broadcast/hls/ptv/index.m3u8", REGION),
        Station("jtv", "Jihočeská televize", "https://vysilani.zaktv.cz/broadcast/hls/jtv/index.m3u8", REGION),
        Station("jc1", "JČ1", "https://stream.jc1.cz/hls/jc1.m3u8", REGION),
        Station("utv", "ÚTV", "https://vysilani.zaktv.cz/broadcast/hls/utv/index.m3u8", REGION),
        Station("ocko", "Óčko", "https://ocko-live.ssl.cdn.cra.cz/channels/ocko/playlist.m3u8", OTHER),
        Station("ockoexpres", "Óčko Expres", "https://ocko-live.ssl.cdn.cra.cz/channels/ocko_expres/playlist.m3u8", OTHER),
        Station("ockogold", "Óčko Gold", "https://ocko-live.ssl.cdn.cra.cz/channels/ocko_gold/playlist.m3u8", OTHER),
        Station("retro", "Retro Music TV", "https://stream.mediawork.cz/retrotv/retrotvHQ1/playlist.m3u8", OTHER),
        Station("noe", "TV Noe", "https://n105.quickmedia.tv/noetv/live/noetv/Ifd4_1_4/chunks_dvr_timeshift-0-7200.m3u8", OTHER),
        Station("mnau", "Mňau TV", "https://5ca49f2417d90.streamlock.net/mnau/livestream/playlist.m3u8", OTHER),
    )

    // ---------- uložené ----------
    private val version = mutableIntStateOf(0)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("stanice", Context.MODE_PRIVATE)
    private fun changed() { android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ } }

    private fun ids(ctx: Context, key: String): List<String> = try {
        JSONArray(prefs(ctx).getString(key, "[]")).let { a -> List(a.length()) { a.getString(it) } }
    } catch (e: JSONException) { emptyList() }

    @Volatile private var cache: List<Station>? = null

    fun own(ctx: Context): List<Station> = cache ?: read(Storage(ctx).stations).also { cache = it }
    private fun read(text: String): List<Station> = try {
        JSONArray(text).let { a -> List(a.length()) { Station.of(a.getJSONObject(it)).copy(own = true) } }
    } catch (e: JSONException) { emptyList() }

    fun favorites(ctx: Context): List<String> { version.intValue; return ids(ctx, "oblibene") }
    fun hidden(ctx: Context): List<String> { version.intValue; return ids(ctx, "skryte") }

    /** Všechny viditelné stanice, oblíbené první. V tomhle pořadí se i přepíná při sledování. */
    fun list(ctx: Context): List<Station> {
        version.intValue
        val hide = ids(ctx, "skryte").toSet()
        val all = (BUILT_IN + own(ctx)).filter { it.id !in hide }
        val fav = ids(ctx, "oblibene")
        return fav.mapNotNull { f -> all.firstOrNull { it.id == f } } + all.filter { it.id !in fav }
    }

    private fun saveOwn(ctx: Context, l: List<Station>) { cache = l; Storage(ctx).stations = JSONArray(l.map { it.json() }).toString(); changed() }
    private fun saveIds(ctx: Context, key: String, l: List<String>) { prefs(ctx).edit().putString(key, JSONArray(l).toString()).apply(); changed() }

    fun add(ctx: Context, l: List<Station>) = saveOwn(ctx, (own(ctx).filter { o -> l.none { it.id == o.id } } + l.map { it.copy(own = true) }).distinctBy { it.id })

    /** Úprava vlastní stanice; adresa se mohla změnit a s ní i id. */
    fun replace(ctx: Context, old: Station, new: Station) {
        saveOwn(ctx, own(ctx).map { if (it.id == old.id) new.copy(own = true) else it }.distinctBy { it.id })
        saveIds(ctx, "oblibene", ids(ctx, "oblibene").map { if (it == old.id) new.id else it })
    }

    fun remove(ctx: Context, s: Station) {
        saveIds(ctx, "oblibene", ids(ctx, "oblibene") - s.id)
        if (s.own) saveOwn(ctx, own(ctx).filter { it.id != s.id }) else saveIds(ctx, "skryte", (ids(ctx, "skryte") + s.id).distinct())
    }

    fun showHidden(ctx: Context) = saveIds(ctx, "skryte", emptyList())
    fun toggleFavorite(ctx: Context, s: Station) = ids(ctx, "oblibene").let { saveIds(ctx, "oblibene", if (s.id in it) it - s.id else it + s.id) }

    /** Celé nastavení stanic pro druhé zařízení. */
    fun export(ctx: Context): String = JSONObject().put("moje", Storage(ctx).stations).put("oblibene", prefs(ctx).getString("oblibene", "[]")).put("skryte", prefs(ctx).getString("skryte", "[]")).toString()

    /** Vlastní stanice, které jsou jen tady, zůstanou. */
    fun import(ctx: Context, text: String) {
        val o = JSONObject(text)
        val mine = own(ctx)
        val now = read(o.getString("moje"))
        prefs(ctx).edit().putString("oblibene", o.getString("oblibene")).putString("skryte", o.getString("skryte")).apply()
        saveOwn(ctx, now + mine.filter { m -> now.none { it.id == m.id } })
    }

    /** „Pusť čt 24“, „pusť óčko“. */
    fun byName(ctx: Context, said: String): Station? {
        fun key(s: String) = normTitle(s).replace(" ", "").replace("televize", "tv")
        val q = key(said).let { if (it == "ctdecko" || it == "decko") "ctd" else it }
        return if (q.length < 3) null else list(ctx).firstOrNull { key(it.name) == q }
    }

    // ---------- síť ----------
    private val http by lazy { OkHttpClient.Builder().connectTimeout(12, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }

    private fun request(url: String, ua: String = "", ref: String = ""): Request = try {
        Request.Builder().url(url).header("User-Agent", ua.ifEmpty { AGENT }).apply { if (ref.isNotEmpty()) header("Referer", ref) }.build()
    } catch (e: IllegalArgumentException) { throw StationException("Adresa není správně napsaná.") }

    class Stream(val url: String, val type: String)

    /** Odkaz k přehrání a jeho druh (m3u8, mpd, jinak přímý proud). Blokující. */
    fun resolve(s: Station): Stream {
        if (s.url.startsWith("ct:")) return Stream(ctLink(s.url.removePrefix("ct:")), "m3u8")
        val path = s.url.substringBefore('?').lowercase()
        listOf("m3u8", "mpd").firstOrNull { path.endsWith(".$it") }?.let { return Stream(s.url, it) }
        if (path.endsWith(".ts") || path.endsWith(".mp4")) return Stream(s.url, path.substringAfterLast('.'))
        return try {
            http.newCall(request(s.url, s.ua, s.ref)).execute().use { r ->
                if (!r.isSuccessful) throw StationException(refused(r.code))
                Stream(s.url, kind(head(r)))
            }
        } catch (e: IOException) { throw StationException("Stanice neodpovídá.") }
    }

    private fun refused(code: Int) = if (code == 401 || code == 403) "Stanice přístup odmítla. Vysílá možná jen pro předplatitele nebo jen v některých zemích." else "Stanice na téhle adrese není (chyba $code)."
    private fun head(r: okhttp3.Response): String = r.peekBody(2048).string().trimStart('\uFEFF', ' ', '\r', '\n')
    private fun kind(head: String) = when { head.startsWith("#EXTM3U") -> "m3u8"; "<MPD" in head -> "mpd"; else -> "ts" }

    private fun ctLink(channel: String): String = try {
        http.newCall(request("https://api.ceskatelevize.cz/video/v1/playlist-live/v1/stream-data/channel/$channel?canPlayDrm=false&streamType=hls&quality=web&maxQualityCount=5")).execute().use { r ->
            if (!r.isSuccessful) throw StationException("Česká televize teď neodpovídá (chyba ${r.code}).")
            val url = JSONObject(r.body?.string().orEmpty()).optJSONObject("streamUrls")?.optString("main").orEmpty()
            when {
                url.isEmpty() -> throw StationException("Stanice teď nevysílá.")
                // Některé pořady smí hrát jen v aplikaci ČT.
                "drmOnly=true" in url -> throw StationException("Tenhle pořad pouští Česká televize jen ve své aplikaci iVysílání.")
                else -> url
            }
        }
    } catch (e: IOException) { throw StationException("Česká televize neodpovídá. Funguje internet?") } catch (e: JSONException) { throw StationException("Česká televize poslala něco, čemu nerozumím.") }

    /** Právě běžící pořady ČT, klíč je url stanice („ct:CH_1“). Výpadek = prázdno. Blokující. */
    fun onAir(): Map<String, OnAir> = try {
        val q = "{liveBroadcastFind{id current{title previewImage(width:480,height:270) startsAt endsAt} next{title}}}"
        http.newCall(request("https://api.ceskatelevize.cz/graphql/?query=" + java.net.URLEncoder.encode(q, "UTF-8"))).execute().use { r -> parseOnAir(r.body?.string().orEmpty()) }
    } catch (e: IOException) { emptyMap() } catch (e: JSONException) { emptyMap() }

    fun parseOnAir(text: String): Map<String, OnAir> {
        val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.ROOT).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        fun time(s: String) = try { f.parse(s)?.time ?: 0L } catch (e: java.text.ParseException) { 0L }
        fun JSONObject.str(k: String) = if (isNull(k)) "" else optString(k)
        val a = JSONObject(text).getJSONObject("data").getJSONArray("liveBroadcastFind")
        return List(a.length()) { a.getJSONObject(it) }.mapNotNull { o ->
            val c = o.optJSONObject("current") ?: return@mapNotNull null
            "ct:" + o.str("id") to OnAir(c.str("title"), c.str("previewImage"), time(c.str("startsAt")), time(c.str("endsAt")), o.optJSONObject("next")?.str("title").orEmpty())
        }.toMap()
    }

    // ---------- přidávání ----------
    fun idOf(url: String) = "v" + MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    /** Adresa stanice, nebo seznamu stanic. Blokující. */
    fun load(input: String, name: String): List<Station> {
        val url = input.trim().let { if ("://" in it) it else "http://$it" }
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) throw StationException("Umím jen adresy začínající http:// nebo https://.")
        // Odkaz poskytovatele se jménem a heslem: zeptat se rovnou jeho serveru, dostanu jen živé stanice bez tisíců filmů.
        account(url)?.let { (server, user, pass) -> try { return iptv(server, user, pass) } catch (e: StationException) { /* zkusit ho jako obyčejný seznam */ } }
        try {
            http.newCall(request(url)).execute().use { r ->
                if (!r.isSuccessful) throw StationException(refused(r.code))
                val h = head(r)
                if (h.startsWith("#EXTM3U") || h.startsWith("#EXTINF")) {
                    val src = r.body!!.source()
                    if (src.request(MAX_LIST)) throw StationException("Seznam je moc velký.")
                    val text = src.readUtf8()
                    // Seznam s částmi videa je sama stanice, ne seznam stanic.
                    if ("#EXT-X-" !in text) return parse(text, r.request.url.toString()).ifEmpty { throw StationException("V seznamu není žádná stanice, kterou umím přehrát.") }
                } else if (h.startsWith("<!doctype html", true) || h.startsWith("<html", true)) throw StationException("Na téhle adrese je webová stránka, ne vysílání.")
            }
        } catch (e: IOException) { throw StationException("Adresa neodpovídá.") }
        return listOf(Station(idOf(url), name.trim().ifEmpty { url.substringAfter("://").substringBefore('/') }, url, own = true))
    }

    /** Server, jméno a heslo z odkazu „…/get.php?username=…&password=…“. */
    fun account(url: String): Triple<String, String, String>? {
        if (!url.substringBefore('?').endsWith("/get.php")) return null
        val q = url.substringAfter('?', "").split('&').associate { it.substringBefore('=') to java.net.URLDecoder.decode(it.substringAfter('=', "").replace("+", "%2B"), "UTF-8") }
        return Triple(url.substringBefore("/get.php"), q["username"]?.ifEmpty { null } ?: return null, q["password"]?.ifEmpty { null } ?: return null)
    }

    /** Živé stanice z účtu IPTV (Xtream Codes: server, jméno, heslo). Blokující. */
    fun iptv(server: String, user: String, pass: String): List<Station> {
        val base = server.trim().let { if ("://" in it) it else "http://$it" }.trimEnd('/').removeSuffix("/player_api.php").removeSuffix("/get.php")
        fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
        fun ask(action: String): String = try {
            http.newCall(request("$base/player_api.php?username=${enc(user)}&password=${enc(pass)}" + if (action.isEmpty()) "" else "&action=$action")).execute().use { r ->
                if (r.code == 401 || r.code == 403) throw StationException("Server jméno nebo heslo odmítl.")
                if (!r.isSuccessful) throw StationException("Server IPTV na téhle adrese není (chyba ${r.code}).")
                r.body?.string().orEmpty()
            }
        } catch (e: IOException) { throw StationException("Server IPTV neodpovídá. Zkontroluj adresu i port.") }
        try {
            val info = JSONObject(ask("")).optJSONObject("user_info") ?: throw StationException("Tohle není server IPTV.")
            if (info.optInt("auth", 1) == 0) throw StationException("Špatné jméno nebo heslo.")
            when (info.optString("status").lowercase()) {
                "expired" -> throw StationException("Předplatné IPTV vypršelo.")
                "banned", "disabled" -> throw StationException("Účet IPTV je zablokovaný.")
            }
            val formats = info.optJSONArray("allowed_output_formats")?.toString().orEmpty()
            val ext = if (formats.isEmpty() || "m3u8" in formats) "m3u8" else "ts"
            val groups = try { JSONArray(ask("get_live_categories")).let { a -> List(a.length()) { a.getJSONObject(it) } }.associate { it.optString("category_id") to it.optString("category_name") } } catch (e: JSONException) { emptyMap() }
            val a = JSONArray(ask("get_live_streams"))
            return List(a.length()) { a.getJSONObject(it) }.filter { it.optString("stream_id").isNotEmpty() && !it.isNull("stream_id") }.map { o ->
                val url = "$base/live/${enc(user)}/${enc(pass)}/${o.optString("stream_id")}.$ext"
                Station(idOf(url), o.optString("name").trim().ifEmpty { "Stanice ${o.optString("stream_id")}" }, url, groups[o.optString("category_id")].orEmpty(), if (o.isNull("stream_icon")) "" else o.optString("stream_icon"), own = true)
            }.distinctBy { it.id }.ifEmpty { throw StationException("Na účtu není žádná živá stanice.") }
        } catch (e: JSONException) { throw StationException("Tohle není server IPTV.") }
    }

    private val ATTR = Regex("([A-Za-z0-9-]+)=\"([^\"]*)\"")

    /** Seznam stanic M3U, jak ho dávají poskytovatelé IPTV. */
    fun parse(text: String, base: String = ""): List<Station> {
        val out = LinkedHashMap<String, Station>()
        var name = ""; var logo = ""; var group = ""; var ua = ""; var ref = ""; var locked = false
        fun clear() { name = ""; logo = ""; group = ""; ua = ""; ref = ""; locked = false }
        text.trimStart('\uFEFF').lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { l ->
            when {
                l.startsWith("#EXTINF", true) -> {
                    val a = ATTR.findAll(l).associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    logo = a["tvg-logo"].orEmpty()
                    group = a["group-title"].orEmpty()
                    ua = a["http-user-agent"] ?: a["user-agent"] ?: ua
                    name = l.replace(ATTR, "").substringAfter(',', "").trim().ifEmpty { a["tvg-name"].orEmpty() }
                }
                l.startsWith("#EXTGRP:", true) -> group = l.substringAfter(':').trim()
                l.startsWith("#EXTVLCOPT:http-user-agent=", true) -> ua = l.substringAfter('=')
                l.startsWith("#EXTVLCOPT:http-referrer=", true) -> ref = l.substringAfter('=')
                // Stanice chráněné DRM appka nepřehraje.
                l.startsWith("#KODIPROP:inputstream.adaptive.license", true) -> locked = true
                l.startsWith("#") -> Unit
                else -> {
                    val opts = l.substringAfter('|', "").split('&').associate { it.substringBefore('=').lowercase() to java.net.URLDecoder.decode(it.substringAfter('=', "").replace("%(?![0-9a-fA-F]{2})".toRegex(), "%25").replace("+", "%2B"), "UTF-8") }
                    var url = l.substringBefore('|')
                    if ("://" !in url && base.isNotEmpty()) url = try { java.net.URI(base).resolve(url).toString() } catch (e: Exception) { url }
                    if (!locked && (url.startsWith("http://", true) || url.startsWith("https://", true))) {
                        val id = idOf(url)
                        out[id] = Station(id, name.ifEmpty { url.substringAfterLast('/') }, url, group, logo, opts["user-agent"] ?: ua, opts["referer"] ?: opts["referrer"] ?: ref, true)
                    }
                    clear()
                }
            }
        }
        return out.values.toList()
    }

    // ---------- přehrání ----------
    fun intent(ctx: Context, s: Station, stream: Stream): Intent = Intent(ctx, PlayerActivity::class.java)
        .putExtra(PlayerActivity.EXTRA_URL, stream.url).putExtra(PlayerActivity.EXTRA_TITLE, s.name).putExtra(PlayerActivity.EXTRA_IDENT, s.ident)
        .putExtra(PlayerActivity.EXTRA_TYPE, stream.type).putExtra(PlayerActivity.EXTRA_STATION, s.json().toString())
        .putExtra(PlayerActivity.EXTRA_PROFILE, Profile.current(ctx).id)

    fun mime(type: String) = when (type) { "m3u8" -> "application/x-mpegURL"; "mpd" -> "application/dash+xml"; "mp4" -> "video/mp4"; else -> "video/mp2t" }

    /** Pustí stanici tady, nebo na televizi. Vrací médium, když se má televize teprve vybrat. */
    suspend fun play(ctx: Context, s: Station, tv: Boolean): CastMedia? {
        val stream = withContext(Dispatchers.IO) { resolve(s) }
        if (!tv) { ctx.startActivity(intent(ctx, s, stream)); return null }
        val m = CastMedia(stream.url, s.name, "", mime(stream.type), 0L, false, s.ident, name = s.name, type = stream.type, station = s.json().toString())
        if (Cast.playOnConnected(m)) return null
        val host = TvDiscovery.savedHost(ctx)
        val name = if (host.isNotEmpty()) withContext(Dispatchers.IO) { TvDiscovery.probe(host) } else null
        if (name == null) return m
        Cast.playOnTvApp(TvTarget(TvDiscovery.savedName(ctx).ifEmpty { name }, host, TvReceiverService.PORT), m)
        return null
    }
}

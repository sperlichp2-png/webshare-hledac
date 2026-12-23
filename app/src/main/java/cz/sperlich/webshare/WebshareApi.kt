package cz.sperlich.webshare

import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.StringReader
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

class WebshareException(message: String, val code: String = "") : Exception(message)

data class WsFile(
    val ident: String,
    val name: String,
    val type: String,
    val size: Long,
    val img: String,
    val positive: Int = 0,
    val negative: Int = 0,
    val password: Boolean = false,
    /** Uložené do oblíbených ze sekce pro dospělé. */
    val adult: Boolean = false,
    /** Vlastní složka v oblíbených ("" = bez složky). */
    val folder: String = "",
)

data class AudioTrack(val format: String, val channels: Int, val lang: String)

data class FileInfo(
    val length: Int,
    val width: Int,
    val height: Int,
    val videoFormat: String,
    val audio: List<AudioTrack>,
    val available: Boolean,
)

data class UserInfo(val username: String, val vip: Boolean, val vipUntil: String, val daysLeft: Int)

data class SearchResult(val total: Int, val files: List<WsFile>)

data class WsFolder(val ident: String, val name: String, val path: String)

data class MyListing(val folders: List<WsFolder>, val files: List<WsFile>)

/** Tělo požadavku, které soubor čte postupně z disku (velké soubory) a hlásí průběh. */
class StreamBody(
    private val open: () -> java.io.InputStream,
    private val size: Long,
    private val onProgress: (Long) -> Unit,
) : okhttp3.RequestBody() {
    override fun contentType() = "application/octet-stream".toMediaType()
    override fun contentLength() = size
    override fun isOneShot() = true
    override fun writeTo(sink: okio.BufferedSink) {
        open().use { inp ->
            val buf = ByteArray(64 * 1024)
            var done = 0L
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                sink.write(buf, 0, n)
                done += n
                onProgress(done)
            }
        }
    }
}

/** Klient pro API Webshare.cz – stejné volání jako v Kodi doplňku plugin.video.webshare.hledani. */
class WebshareApi(@Volatile var token: String, private val deviceUuid: String) {

    companion object {
        private const val API = "https://webshare.cz/api/"
        private val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .connectionPool(okhttp3.ConnectionPool(12, 2, TimeUnit.MINUTES))
            .build()

        private const val SEARCH_TTL = 10 * 60_000L
        private val searches = object : LinkedHashMap<String, Pair<Long, SearchResult>>(64, 0.75f, true) {
            override fun removeEldestEntry(e: Map.Entry<String, Pair<Long, SearchResult>>) = size > 150
        }

        private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
        fun md5(s: String) = hex(MessageDigest.getInstance("MD5").digest(s.toByteArray(Charsets.UTF_8)))
        fun sha1(s: String) = hex(MessageDigest.getInstance("SHA-1").digest(s.toByteArray(Charsets.UTF_8)))
    }

    private fun call(endpoint: String, params: Map<String, String>): Element {
        val form = FormBody.Builder()
        params.forEach { (k, v) -> form.add(k, v) }
        if (token.isNotEmpty() && "wst" !in params) form.add("wst", token)
        val req = Request.Builder()
            .url("$API$endpoint/")
            .post(form.build())
            .header("Accept", "text/xml; charset=UTF-8")
            .header("User-Agent", "WebshareHledac/${BuildConfig.VERSION_NAME} (Android)")
            .build()
        val raw = try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw WebshareException("Webshare odpověděl chybou HTTP ${resp.code}")
                resp.body?.string() ?: ""
            }
        } catch (e: WebshareException) {
            throw e
        } catch (e: Exception) {
            throw WebshareException("Nepodařilo se spojit s Webshare. Zkontroluj připojení k internetu.")
        }
        val root = try {
            DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(InputSource(StringReader(raw))).documentElement
        } catch (e: Exception) {
            throw WebshareException("Webshare vrátil neočekávanou odpověď")
        }
        if (root.text("status") != "OK") {
            val code = root.text("code")
            val msg = root.text("message").ifEmpty { code.ifEmpty { "Neznámá chyba" } }
            throw WebshareException(msg, code)
        }
        return root
    }

    // ---------- přihlášení ----------
    fun login(username: String, password: String): String {
        token = ""
        val salt = call("salt", mapOf("username_or_email" to username)).text("salt")
        if (salt.isEmpty()) throw WebshareException("Uživatel nenalezen")
        val pwHash = sha1(Md5Crypt.crypt(password, salt))
        val digest = md5("$username:Webshare:$password")
        val root = call(
            "login", mapOf(
                "username_or_email" to username,
                "password" to pwHash,
                "digest" to digest,
                "keep_logged_in" to "1",
            )
        )
        val t = root.text("token")
        if (t.isEmpty()) throw WebshareException("Přihlášení selhalo")
        token = t
        return t
    }

    fun userData(): UserInfo {
        val root = call("user_data", emptyMap())
        val vipDays = root.int("vip_days")
        val vip = root.text("vip") in setOf("1", "true", "yes") || vipDays > 0 ||
            root.int("vip_hours") > 0 || root.int("vip_minutes") > 0
        val until = root.text("vip_until")
        val left = try {
            val end = LocalDateTime.parse(until.take(19), DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
            maxOf(0L, java.time.Duration.between(LocalDateTime.now(), end).toDays()).toInt()
        } catch (e: Exception) {
            vipDays
        }
        return UserInfo(root.text("username"), vip, until, if (vip) left else 0)
    }

    // ---------- hledání a přehrávání ----------
    /** Stejný dotaz do deseti minut se neopakuje (stránka titulu, další díl, dostupnost). Prázdné odpovědi se nepamatují. */
    fun search(what: String, category: String, sort: String, limit: Int, offset: Int): SearchResult {
        val key = listOf(token, NameParser.stripDiacritics(what).lowercase().trim(), category, sort, limit, offset).joinToString("|")
        synchronized(searches) { searches[key] }?.let { (at, r) -> if (System.currentTimeMillis() - at < SEARCH_TTL) return r }
        val r = searchNow(what, category, sort, limit, offset)
        if (r.files.isNotEmpty()) synchronized(searches) { searches[key] = System.currentTimeMillis() to r }
        return r
    }

    private fun searchNow(what: String, category: String, sort: String, limit: Int, offset: Int): SearchResult {
        val root = call(
            "search", mapOf(
                "what" to what,
                "category" to category,
                "sort" to sort,
                "limit" to limit.toString(),
                "offset" to offset.toString(),
            )
        )
        val files = root.children("file").map { f ->
            WsFile(
                ident = f.text("ident"),
                name = f.text("name"),
                type = f.text("type").lowercase(),
                size = f.text("size").toLongOrNull() ?: 0L,
                img = absUrl(f.text("img")),
                positive = f.int("positive_votes"),
                negative = f.int("negative_votes"),
                password = f.text("password") == "1",
            )
        }.filter { it.ident.isNotEmpty() }
        return SearchResult(root.int("total"), files)
    }

    fun fileInfo(ident: String): FileInfo {
        val root = call("file_info", mapOf("ident" to ident))
        val video = root.child("video")?.children("stream")?.firstOrNull()
        val audio = root.child("audio")?.children("stream").orEmpty().map {
            AudioTrack(it.text("format"), it.int("channels"), it.text("language").lowercase())
        }
        return FileInfo(
            length = root.int("length"),
            width = root.int("width").takeIf { it > 0 } ?: (video?.int("width") ?: 0),
            height = root.int("height").takeIf { it > 0 } ?: (video?.int("height") ?: 0),
            videoFormat = video?.text("format") ?: root.text("format"),
            audio = audio,
            available = root.text("available") != "0",
        )
    }

    /** downloadType: "video_stream" pro přehrávání, "file_download" pro stažení. */
    fun fileLink(ident: String, downloadType: String = "video_stream"): String {
        val root = call(
            "file_link", mapOf(
                "ident" to ident,
                "download_type" to downloadType,
                "device_uuid" to deviceUuid,
                "force_https" to "1",
            )
        )
        val link = root.text("link")
        if (link.isEmpty()) throw WebshareException("Webshare nevrátil odkaz na soubor")
        return link
    }

    // ---------- moje soubory ----------
    /**
     * Vlastní soubory a složky v dané cestě („/“ = kořen). sortBy: name, size, downloads, created.
     * Soukromé a veřejné jsou dva oddělené stromy; bez parametru private vrací Webshare jen veřejné.
     */
    fun myFiles(path: String, private: Boolean, sortBy: String, sortOrder: String): MyListing {
        val folders = ArrayList<WsFolder>()
        val files = ArrayList<WsFile>()
        val page = 300
        for (n in 0 until 10) {
            val root = call(
                "files", mapOf(
                    "path" to path, "private" to flag(private), "sort_by" to sortBy, "sort_order" to sortOrder,
                    "limit" to "$page", "offset" to "${n * page}",
                )
            )
            val d = root.children("folder")
            val f = root.children("file")
            folders += d.filter { it.text("removed") != "1" }.map { WsFolder(it.text("ident"), it.text("name"), it.text("path")) }.filter { it.name.isNotEmpty() }
            files += f.filter { it.text("removed") != "1" }.map {
                WsFile(
                    ident = it.text("ident"), name = it.text("name"),
                    type = it.text("type").lowercase().ifEmpty { it.text("name").substringAfterLast('.', "").lowercase() },
                    size = it.text("size").toLongOrNull() ?: 0L, img = "", password = it.text("password") == "1",
                )
            }.filter { it.ident.isNotEmpty() }
            if (d.size + f.size < page) break
        }
        return MyListing(folders.distinctBy { it.ident.ifEmpty { it.name } }, files.distinctBy { it.ident })
    }

    private fun flag(on: Boolean) = if (on) "1" else "0"

    fun createFolder(path: String, private: Boolean) {
        call("create_folder", mapOf("path" to path, "private" to flag(private)))
    }

    fun removeFile(ident: String) {
        call("remove_file", mapOf("ident" to ident))
    }

    fun renameFile(ident: String, name: String) {
        call("rename_file", mapOf("ident" to ident, "name" to name))
    }

    /** Přesune soubor nebo složku. dest = cílová složka. */
    fun moveFile(src: String, srcPrivate: Boolean, dest: String, destPrivate: Boolean) {
        call("move_file", mapOf("src" to src, "src_private" to flag(srcPrivate), "dest" to dest.trimEnd('/') + "/", "dest_private" to flag(destPrivate)))
    }

    /** Nahraje soubor na Webshare do složky [folder] (cesta). Vrátí ident nového souboru. */
    fun upload(
        name: String,
        folder: String,
        private: Boolean,
        size: Long,
        open: () -> java.io.InputStream,
        onProgress: (Long) -> Unit,
    ): String {
        val url = call("upload_url", emptyMap()).text("url")
        if (url.isEmpty()) throw WebshareException("Webshare nevrátil adresu pro nahrání")
        val client = http.newBuilder()
            .writeTimeout(0, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .build()

        fun attempt(field: String): String {
            val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
                .addFormDataPart("name", java.net.URLEncoder.encode(name, "UTF-8"))
                .addFormDataPart("wst", token)
                .addFormDataPart("folder", java.net.URLEncoder.encode(folder.trimEnd('/') + "/", "UTF-8"))
                .addFormDataPart("private", if (private) "1" else "0")
                .addFormDataPart("adult", "0")
                .addFormDataPart("total", size.toString())
                .addFormDataPart(field, name, StreamBody(open, size, onProgress))
                .build()
            val raw = client.newCall(Request.Builder().url(url).post(body).build()).execute().use { r ->
                if (!r.isSuccessful) throw WebshareException("Nahrávání selhalo (HTTP ${r.code})")
                r.body?.string() ?: ""
            }
            return Regex("<ident>([^<]+)</ident>").find(raw)?.groupValues?.get(1)
                ?: Regex("\"ident\"\\s*:\\s*\"([^\"]+)\"").find(raw)?.groupValues?.get(1)
                ?: ""
        }
        try {
            val id = attempt("file").ifEmpty { attempt("data") }
            if (id.isEmpty()) throw WebshareException("Webshare nahrání nepotvrdil")
            return id
        } catch (e: WebshareException) {
            throw e
        } catch (e: Exception) {
            throw WebshareException("Nahrávání se přerušilo. Zkontroluj připojení a zkus to znovu.")
        }
    }

    /** Stáhne menší soubor (titulky) do paměti. */
    fun downloadBytes(url: String, maxBytes: Long = 5L * 1024 * 1024): ByteArray {
        val req = Request.Builder().url(url).header("User-Agent", "WebshareHledac/${BuildConfig.VERSION_NAME} (Android)").build()
        try {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw WebshareException("Stažení selhalo (HTTP ${resp.code})")
                val body = resp.body ?: throw WebshareException("Prázdná odpověď")
                if (body.contentLength() > maxBytes) throw WebshareException("Soubor je na titulky moc velký")
                return body.bytes()
            }
        } catch (e: WebshareException) {
            throw e
        } catch (e: Exception) {
            throw WebshareException("Stažení selhalo, zkontroluj připojení.")
        }
    }

    private fun absUrl(u: String) = when {
        u.isEmpty() -> ""
        u.startsWith("//") -> "https:$u"
        u.startsWith("/") -> "https://webshare.cz$u"
        else -> u
    }
}

// ---------- pomocné funkce pro XML ----------
internal fun Element.child(tag: String): Element? {
    val nodes = childNodes
    for (i in 0 until nodes.length) {
        val n = nodes.item(i)
        if (n is Element && n.tagName == tag) return n
    }
    return null
}

internal fun Element.children(tag: String): List<Element> {
    val out = ArrayList<Element>()
    val nodes = childNodes
    for (i in 0 until nodes.length) {
        val n = nodes.item(i)
        if (n is Element && n.tagName == tag) out.add(n)
    }
    return out
}

internal fun Element.text(tag: String): String = child(tag)?.textContent?.trim() ?: ""

internal fun Element.int(tag: String): Int = text(tag).toDoubleOrNull()?.toInt() ?: 0

/** md5crypt ($1$) – Webshare ho používá pro hash hesla (port z Kodi doplňku). */
object Md5Crypt {
    private const val ITOA64 = "./0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"

    private fun to64(value: Int, count: Int): String {
        var v = value
        val sb = StringBuilder()
        repeat(count) {
            sb.append(ITOA64[v and 0x3f])
            v = v ushr 6
        }
        return sb.toString()
    }

    private fun md5(b: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(b)

    fun crypt(password: String, saltIn: String, magic: String = "\$1\$"): String {
        val pw = password.toByteArray(Charsets.UTF_8)
        var salt = saltIn
        if (salt.startsWith(magic)) salt = salt.substring(magic.length)
        salt = salt.split("$", limit = 2)[0].take(8)
        val s = salt.toByteArray(Charsets.UTF_8)

        var ctx = pw + magic.toByteArray(Charsets.UTF_8) + s
        var fin = md5(pw + s + pw)
        var pl = pw.size
        while (pl > 0) {
            ctx += fin.copyOfRange(0, minOf(16, pl))
            pl -= 16
        }
        var i = pw.size
        while (i != 0) {
            ctx += if ((i and 1) != 0) byteArrayOf(0) else pw.copyOfRange(0, 1)
            i = i shr 1
        }
        fin = md5(ctx)

        for (k in 0 until 1000) {
            var c = if ((k and 1) != 0) pw else fin
            if (k % 3 != 0) c += s
            if (k % 7 != 0) c += pw
            c += if ((k and 1) != 0) fin else pw
            fin = md5(c)
        }

        val f = IntArray(16) { fin[it].toInt() and 0xff }
        val out = to64((f[0] shl 16) or (f[6] shl 8) or f[12], 4) +
            to64((f[1] shl 16) or (f[7] shl 8) or f[13], 4) +
            to64((f[2] shl 16) or (f[8] shl 8) or f[14], 4) +
            to64((f[3] shl 16) or (f[9] shl 8) or f[15], 4) +
            to64((f[4] shl 16) or (f[10] shl 8) or f[5], 4) +
            to64(f[11], 2)
        return magic + salt + "$" + out
    }
}

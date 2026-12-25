package cz.sperlich.webshare

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.mutableIntStateOf
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.jcraft.jsch.SftpException
import com.jcraft.jsch.SftpProgressMonitor
import com.jcraft.jsch.UIKeyboardInteractive
import com.jcraft.jsch.UserInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Disk v síti (SFTP). id se počítá z adresy a uživatele, takže je v telefonu i televizi stejné a pozice se synchronizují. */
data class Disk(val name: String, val host: String, val port: Int, val user: String, val pass: String, val dir: String) {
    val id: String get() = MessageDigest.getInstance("SHA-256").digest("$user@${host.lowercase()}:$port".toByteArray()).take(6).joinToString("") { "%02x".format(it) }
    val label get() = name.ifBlank { host }
    // Heslo se nesmí dostat do žádného výpisu.
    override fun toString() = "Disk($user@$host:$port)"
}

data class DiskFile(val name: String, val path: String, val folder: Boolean, val size: Long, val time: Long)

class DiskException(message: String, val changedKey: Boolean = false, val missing: Boolean = false) : Exception(message)

object Disks {
    private val version = mutableIntStateOf(0)
    private const val SCHEME = "sftp://"

    // ---------- uložené disky (hesla šifrovaně) ----------
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("disky", Context.MODE_PRIVATE)

    fun read(ctx: Context): List<Disk> = try {
        val st = Storage(ctx)
        JSONArray(prefs(ctx).getString("seznam", "[]")).let { a ->
            List(a.length()) { i ->
                val d = of(a.getJSONObject(i))
                d.copy(pass = st.diskPass(d.id))
            }
        }
    } catch (e: Exception) { emptyList() }

    fun list(ctx: Context): List<Disk> { version.intValue; return read(ctx) }
    fun find(ctx: Context, id: String) = read(ctx).firstOrNull { it.id == id }

    private fun of(o: JSONObject) = Disk(o.optString("name"), o.getString("host"), o.optInt("port", 22), o.getString("user"), o.optString("pass"), o.optString("dir"))
    private fun json(d: Disk, pass: Boolean) = JSONObject().put("name", d.name).put("host", d.host).put("port", d.port).put("user", d.user).put("dir", d.dir).apply { if (pass) put("pass", d.pass) }

    private fun write(ctx: Context, l: List<Disk>) {
        prefs(ctx).edit().putString("seznam", JSONArray(l.map { json(it, false) }).toString()).commit()
        android.os.Handler(android.os.Looper.getMainLooper()).post { version.intValue++ }
    }

    /** old = disk, který se upravuje (jeho adresa se mohla změnit). */
    fun save(ctx: Context, d: Disk, old: String? = null) {
        // Beze změny: neshazovat spojení, ze kterého se možná právě hraje.
        if (old == null && find(ctx, d.id) == d) return
        disconnect(d.id)
        if (old != null && old != d.id) { disconnect(old); Storage(ctx).setDiskPass(old, null) }
        Storage(ctx).setDiskPass(d.id, d.pass)
        val l = read(ctx)
        write(ctx, if (l.any { it.id == (old ?: d.id) }) l.map { if (it.id == (old ?: d.id)) d else it }.distinctBy { it.id } else l.filter { it.id != d.id } + d)
    }

    fun remove(ctx: Context, d: Disk) {
        disconnect(d.id)
        Storage(ctx).setDiskPass(d.id, null)
        write(ctx, read(ctx).filter { it.id != d.id })
    }

    // ---------- adresy ----------
    fun isDisk(s: String?) = s?.startsWith(SCHEME) == true
    fun url(d: Disk, path: String) = SCHEME + d.id + Uri.encode(path, "/")
    fun parse(url: String): Pair<String, String> = url.removePrefix(SCHEME).let { it.substringBefore('/') to "/" + Uri.decode(it.substringAfter('/', "")) }
    fun item(d: Disk, f: DiskFile) = Item.of(WsFile(url(d, f.path), f.name, f.name.substringAfterLast('.', "").lowercase(), f.size, ""))

    // ---------- spojení ----------
    private val sessions = ConcurrentHashMap<String, Session>()
    private val locks = ConcurrentHashMap<String, Any>()
    private fun hosts(ctx: Context) = File(ctx.filesDir, "disky_klice").apply { if (!exists()) createNewFile() }

    private class Login(val pass: String) : UserInfo, UIKeyboardInteractive {
        var changed = false
        override fun getPassphrase(): String? = null
        override fun getPassword() = pass
        override fun promptPassword(message: String?) = true
        override fun promptPassphrase(message: String?) = false
        // Nový disk se přijme a jeho klíč se zapamatuje; když se klíč změní, spojení se odmítne.
        override fun promptYesNo(message: String?): Boolean {
            changed = message?.contains("CHANGED") == true
            return !changed
        }
        override fun showMessage(message: String?) {}
        override fun promptKeyboardInteractive(destination: String?, name: String?, instruction: String?, prompt: Array<out String>?, echo: BooleanArray?) = Array(prompt?.size ?: 0) { pass }
    }

    private fun session(ctx: Context, d: Disk): Session = synchronized(locks.getOrPut(d.id) { Any() }) {
        sessions[d.id]?.let { if (it.isConnected) return it }
        val login = Login(d.pass)
        try {
            val s = JSch().apply { setKnownHosts(hosts(ctx).absolutePath) }.getSession(d.user, d.host, d.port)
            s.setPassword(d.pass)
            s.userInfo = login
            s.setConfig("StrictHostKeyChecking", "ask")
            s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
            // Na televizi je znát, že tahle šifra má podporu v procesoru.
            listOf("cipher.s2c", "cipher.c2s").forEach { k -> s.setConfig(k, (listOf("aes128-ctr") + s.getConfig(k).split(',')).distinct().joinToString(",")) }
            s.setServerAliveInterval(15_000)
            s.setServerAliveCountMax(2)
            s.connect(10_000)
            sessions[d.id] = s
            return s
        } catch (e: JSchException) {
            throw explain(e, login.changed)
        }
    }

    /** Nový kanál pro jedno čtení; kdo si ho vzal, ten ho zavře. */
    fun open(ctx: Context, d: Disk): ChannelSftp {
        repeat(2) { n ->
            val s = session(ctx, d)
            try {
                return (s.openChannel("sftp") as ChannelSftp).apply { setBulkRequests(48); connect(10_000) }
            } catch (e: JSchException) {
                // Spojení mezitím usnulo: jednou navázat znovu.
                disconnect(d.id)
                if (n == 1) throw explain(e, false)
            }
        }
        throw DiskException("Disk neodpovídá.")
    }

    fun disconnect(id: String) { sessions.remove(id)?.let { try { it.disconnect() } catch (e: Exception) { /* už je pryč */ } } }

    /** Zapomene uložený klíč disku (po přeinstalaci serveru). */
    fun trustAgain(ctx: Context, d: Disk) {
        disconnect(d.id)
        val names = setOf(d.host, "[${d.host}]:${d.port}")
        val f = hosts(ctx)
        f.writeText(f.readLines().filter { l -> l.substringBefore(' ').split(',').none { it in names } }.joinToString("") { it + "\n" })
    }

    private fun explain(e: JSchException, changed: Boolean): DiskException {
        val m = e.message.orEmpty()
        val c = e.cause
        return when {
            changed || "changed" in m.lowercase() -> DiskException("Disk se hlásí jiným klíčem než minule. Pokud jsi ho nepřeinstaloval, nepokračuj.", changedKey = true)
            m.startsWith("Auth") || "Too many authentication" in m -> DiskException("Špatné jméno nebo heslo.")
            "Algorithm negotiation" in m -> DiskException("Disk používá šifrování, které appka neumí.")
            c is java.net.UnknownHostException || "UnknownHost" in m -> DiskException("Adresu disku se nepodařilo najít.")
            c is java.net.ConnectException && "refused" in c.message.orEmpty() -> DiskException("Na této adrese SFTP neběží. Zkontroluj port a zapnuté SSH/SFTP.")
            else -> DiskException("Disk neodpovídá. Je zapnutý a jsi ve stejné síti? Se zapnutou VPN to nemusí jít.")
        }
    }

    private fun <T> work(ctx: Context, d: Disk, f: (ChannelSftp) -> T): T {
        val ch = open(ctx, d)
        try {
            return f(ch)
        } catch (e: SftpException) {
            throw when (e.id) {
                ChannelSftp.SSH_FX_NO_SUCH_FILE -> DiskException("Na disku už to není.", missing = true)
                ChannelSftp.SSH_FX_PERMISSION_DENIED -> DiskException("K tomuhle na disku nemáš práva.")
                else -> if (ch.isConnected && ch.session.isConnected) DiskException("Disk to odmítl.") else DiskException("Spojení s diskem se přerušilo.")
            }
        } catch (e: JSchException) {
            throw explain(e, false)
        } finally {
            ch.disconnect()
        }
    }

    /** JSch bere * a ? jako zástupné znaky, v názvech filmů ale mohou být doopravdy. */
    fun quote(path: String) = path.replace(Regex("[\\\\*?]")) { "\\" + it.value }

    // ---------- soubory (blokující) ----------
    /** Výchozí složka: nastavená, jinak domovská. Zároveň ověří přihlášení. */
    fun home(ctx: Context, d: Disk): String = work(ctx, d) { ch ->
        val p = d.dir.trim().ifEmpty { return@work ch.pwd() }.let { if (it.startsWith("/")) it else WsPath.join(ch.pwd(), it) }
        if (!ch.stat(quote(p)).isDir) throw DiskException("Složka „$p“ na disku není.")
        p.trimEnd('/').ifEmpty { "/" }
    }

    fun files(ctx: Context, d: Disk, dir: String): List<DiskFile> = work(ctx, d) { ch ->
        ch.ls(quote(dir)).map { it as ChannelSftp.LsEntry }.filter { !it.filename.startsWith(".") }.map { e ->
            val p = WsPath.join(dir, e.filename)
            val at = if (e.attrs.isLink) try { ch.stat(quote(p)) } catch (x: SftpException) { e.attrs } else e.attrs
            DiskFile(e.filename, p, at.isDir, at.size, at.mTime * 1000L)
        }
    }

    fun mkdir(ctx: Context, d: Disk, dir: String, name: String) = work(ctx, d) { it.mkdir(WsPath.join(dir, name)) }
    fun rename(ctx: Context, d: Disk, f: DiskFile, name: String) = work(ctx, d) { it.rename(quote(f.path), WsPath.join(WsPath.parent(f.path), name)) }

    /** Smaže soubor. Složku jen prázdnou, aby se omylem nesmazal půlka disku. */
    fun delete(ctx: Context, d: Disk, f: DiskFile) = work(ctx, d) { ch ->
        if (f.folder) {
            if (ch.ls(quote(f.path)).any { (it as ChannelSftp.LsEntry).filename !in setOf(".", "..") }) throw DiskException("Složka není prázdná. Appka maže jen prázdné složky.")
            ch.rmdir(quote(f.path))
        } else ch.rm(quote(f.path))
    }

    fun bytes(ctx: Context, d: Disk, path: String, max: Int = 5_000_000): ByteArray = work(ctx, d) { ch ->
        if (ch.stat(quote(path)).size > max) throw DiskException("Soubor je moc velký.")
        ch.get(quote(path)).use { it.readBytes() }
    }

    private val SUBS = setOf("srt", "ass", "ssa", "vtt")

    /** Titulky ležící vedle filmu („Film.srt“, „Film.cs.srt“). */
    fun subtitles(files: List<DiskFile>, video: String): List<DiskFile> {
        val base = video.substringBeforeLast('.').lowercase()
        return files.filter { !it.folder && it.name.substringAfterLast('.', "").lowercase() in SUBS && it.name.lowercase().let { n -> n.startsWith("$base.") } }
            .sortedByDescending { Regex("\\.(cs|cz|cze|ces)\\.").containsMatchIn(it.name.lowercase()) }.take(4)
    }

    private val LEAD = Regex("^\\s*(\\d{1,3})\\b")

    /** Další díl ze stejné složky: podle S01E02, nebo když názvy začínají číslem („05 Název“). */
    fun next(files: List<DiskFile>, name: String): DiskFile? {
        val v = files.filter { !it.folder && NameParser.isVideo(WsFile("", it.name, "", it.size, "")) && it.name != name }
        NameParser.episode(name)?.let { (s, e) ->
            val eps = v.mapNotNull { f -> NameParser.episode(f.name)?.let { it to f } }
            return (eps.filter { it.first.first == s && it.first.second > e }.minByOrNull { it.first.second }
                ?: eps.filter { it.first.first == s + 1 }.minByOrNull { it.first.second })?.second
        }
        val n = LEAD.find(name)?.groupValues?.get(1)?.toInt() ?: return null
        return v.firstOrNull { LEAD.find(it.name)?.groupValues?.get(1)?.toInt() == n + 1 }
    }

    fun hasNext(name: String) = NameParser.episode(name) != null || LEAD.containsMatchIn(name)

    fun next(ctx: Context, ident: String): Item? = try {
        val (id, path) = parse(ident)
        find(ctx, id)?.let { d -> next(files(ctx, d, WsPath.parent(path)), path.substringAfterLast('/'))?.let { item(d, it) } }
    } catch (e: DiskException) { null }

    // ---------- hledání v síti ----------
    /** Zařízení v domácí síti, na kterých běží SSH/SFTP. */
    fun scan(): List<String> {
        val me = java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback && (it.name.startsWith("wlan") || it.name.startsWith("eth")) }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<java.net.Inet4Address>().firstOrNull { it.isSiteLocalAddress }?.hostAddress ?: return emptyList()
        val net = me.substringBeforeLast('.')
        val pool = java.util.concurrent.Executors.newFixedThreadPool(48)
        try {
            return (1..254).map { "$net.$it" }.filter { it != me }.map { h ->
                pool.submit<String?> {
                    try {
                        java.net.Socket().use { s ->
                            s.connect(java.net.InetSocketAddress(h, 22), 700)
                            s.soTimeout = 1500
                            val b = ByteArray(4)
                            if (s.getInputStream().read(b) == 4 && String(b) == "SSH-") h else null
                        }
                    } catch (e: IOException) { null }
                }
            }.mapNotNull { it.get() }
        } finally { pool.shutdownNow() }
    }

    // ---------- posílání do televize ----------
    /** Spojení telefonu s televizí není šifrované, proto se disky i s hesly balí zvlášť (ECDH + AES-GCM). */
    object Seal {
        private val mine: KeyPair by lazy { pair() }
        private fun pair() = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.NO_WRAP)
        private fun raw(s: String) = Base64.decode(s, Base64.NO_WRAP)
        private fun secret(me: PrivateKey, other: ByteArray): SecretKeySpec {
            val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(other))
            val z = KeyAgreement.getInstance("ECDH").run { init(me); doPhase(pub, true); generateSecret() }
            return SecretKeySpec(MessageDigest.getInstance("SHA-256").digest(z), "AES")
        }

        /** Veřejný klíč televize. */
        fun key(): String = b64(mine.public.encoded)

        fun close(tvKey: String, disks: List<Disk>) = closeText(tvKey, JSONArray(disks.map { json(it, true) }).toString())

        fun closeText(tvKey: String, text: String): JSONObject {
            val once = pair()
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret(once.private, raw(tvKey))) }
            val data = c.doFinal(text.toByteArray())
            return JSONObject().put("key", b64(once.public.encoded)).put("iv", b64(c.iv)).put("data", b64(data))
        }

        fun open(o: JSONObject): List<Disk> = JSONArray(openText(o)).let { a -> List(a.length()) { of(a.getJSONObject(it)) } }

        fun openText(o: JSONObject): String {
            val c = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, secret(mine.private, raw(o.getString("key"))), GCMParameterSpec(128, raw(o.getString("iv")))) }
            return String(c.doFinal(raw(o.getString("data"))))
        }
    }
}

/** Čtení videa přímo z disku: přehrávač skáče na libovolné místo, nic se nestahuje předem. */
class DiskDataSource(private val ctx: Context) : BaseDataSource(true) {
    private var ch: ChannelSftp? = null
    private var stream: InputStream? = null
    private var uri: Uri? = null
    private var left = 0L
    private var started = false

    override fun open(spec: DataSpec): Long {
        uri = spec.uri
        transferInitializing(spec)
        try {
            val (id, path) = Disks.parse(spec.uri.toString())
            val d = Disks.find(ctx, id) ?: throw DiskException("Tenhle disk tu není přidaný.", missing = true)
            val c = Disks.open(ctx, d).also { ch = it }
            val size = c.stat(Disks.quote(path)).size
            if (spec.position > size) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            left = if (spec.length != C.LENGTH_UNSET.toLong()) minOf(spec.length, size - spec.position) else size - spec.position
            if (left > 0) stream = c.get(Disks.quote(path), null as SftpProgressMonitor?, spec.position)
        } catch (e: DiskException) {
            throw DataSourceException(e, if (e.missing) PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND else PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        } catch (e: SftpException) {
            throw DataSourceException(e, if (e.id == ChannelSftp.SSH_FX_NO_SUCH_FILE) PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND else PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        started = true
        transferStarted(spec)
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (left <= 0) return C.RESULT_END_OF_INPUT
        val n = try {
            stream!!.read(buffer, offset, minOf(length.toLong(), left).toInt())
        } catch (e: IOException) {
            throw DataSourceException(e, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        }
        if (n < 0) throw DataSourceException(EOFException(), PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)
        left -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri() = uri

    override fun close() {
        uri = null
        stream = null
        // Odpojit celý kanál; zavření samotného proudu by čekalo na rozdělaná data.
        ch?.disconnect()
        ch = null
        if (started) { started = false; transferEnded() }
    }
}

/** Podle adresy vybere web, nebo disk v síti. */
class MediaSources(private val ctx: Context, private val web: DataSource.Factory) : DataSource.Factory {
    override fun createDataSource(): DataSource = object : DataSource {
        private val listeners = ArrayList<TransferListener>()
        private var on: DataSource? = null
        override fun addTransferListener(l: TransferListener) { listeners += l }
        override fun open(spec: DataSpec): Long {
            val s = if (Disks.isDisk(spec.uri.toString())) DiskDataSource(ctx) else web.createDataSource()
            listeners.forEach { s.addTransferListener(it) }
            on = s
            return s.open(spec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = on!!.read(buffer, offset, length)
        override fun getUri(): Uri? = on?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = on?.responseHeaders ?: emptyMap()
        override fun close() { on?.close(); on = null }
    }
}

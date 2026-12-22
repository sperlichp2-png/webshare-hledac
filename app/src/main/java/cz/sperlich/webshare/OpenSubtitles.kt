package cz.sperlich.webshare

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Titulky z OpenSubtitles.com přes jejich REST API (vlastní API klíč uživatele, jako v Kodi doplňku).
 * Titulky poskytuje OpenSubtitles.org / OpenSubtitles.com, s nimiž appka není nijak spojená.
 */
object OpenSubtitles {
    const val SITE = "https://www.opensubtitles.com"
    const val CREDIT = "Titulky poskytuje OpenSubtitles.org (opensubtitles.com). PvS Cinema není s OpenSubtitles nijak spojená."

    private const val BASE = "https://api.opensubtitles.com/api/v1/"
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS).build()
    private val JSON_T = "application/json".toMediaType()

    class Sub(val fileId: Long, val name: String, val lang: String, val downloads: Int, val score: Int)

    class OsException(msg: String) : Exception(msg)

    private var token: String? = null
    private var baseUrl: String = BASE

    private fun req(ctx: Context, url: String, body: JSONObject? = null, bearer: String? = null): JSONObject {
        val st = Storage(ctx)
        val b = Request.Builder().url(url)
            .header("Api-Key", st.osKey.trim())
            .header("User-Agent", "PvSCinema v1")
            .header("Accept", "application/json")
        if (bearer != null) b.header("Authorization", "Bearer $bearer")
        if (body != null) b.post(body.toString().toRequestBody(JSON_T))
        http.newCall(b.build()).execute().use { r ->
            val txt = r.body?.string().orEmpty()
            if (!r.isSuccessful) {
                throw OsException(
                    when (r.code) {
                        401, 403 -> "OpenSubtitles odmítl API klíč nebo přihlášení."
                        406 -> "OpenSubtitles: dnes už je vyčerpán limit stahování."
                        429 -> "OpenSubtitles: příliš mnoho požadavků, zkus to za chvíli."
                        else -> "OpenSubtitles neodpověděl (chyba ${r.code})."
                    }
                )
            }
            return try { JSONObject(txt) } catch (e: Exception) { JSONObject() }
        }
    }

    suspend fun search(ctx: Context, fileName: String, title: String): List<Sub> = withContext(Dispatchers.IO) {
        val st = Storage(ctx)
        if (st.osKey.isBlank()) throw OsException("Nejdřív vlož API klíč OpenSubtitles v Účtu.")
        val ep = NameParser.episode(fileName)
        val clean = NameParser.cleanTitle(title.ifBlank { fileName })
        val u = Uri.parse(BASE + "subtitles").buildUpon()
            .appendQueryParameter("languages", st.osLangs.replace(" ", "").ifEmpty { "cs,sk" })
            .appendQueryParameter("query", clean)
        if (ep != null) {
            u.appendQueryParameter("season_number", ep.first.toString())
            u.appendQueryParameter("episode_number", ep.second.toString())
            u.appendQueryParameter("type", "episode")
        }
        val data = req(ctx, u.build().toString()).optJSONArray("data") ?: return@withContext emptyList()
        val vt = NameParser.tokens(fileName.substringBeforeLast('.')).toSet()
        val out = ArrayList<Sub>()
        for (i in 0 until data.length()) {
            val a = data.optJSONObject(i)?.optJSONObject("attributes") ?: continue
            val files = a.optJSONArray("files") ?: continue
            for (k in 0 until files.length()) {
                val f = files.optJSONObject(k) ?: continue
                val rel = a.optString("release").ifEmpty { f.optString("file_name") }
                val rt = NameParser.tokens(rel).toSet()
                val score = if (vt.isEmpty()) 0 else (vt.intersect(rt).size * 100 / vt.size)
                out.add(Sub(f.optLong("file_id"), rel, a.optString("language"), a.optInt("download_count"), score))
            }
        }
        out.sortedWith(compareByDescending<Sub> { it.score }.thenByDescending { it.downloads }).take(40)
    }

    private fun login(ctx: Context) {
        val st = Storage(ctx)
        if (token != null || st.osUser.isBlank()) return
        try {
            val r = req(ctx, BASE + "login", JSONObject().put("username", st.osUser.trim()).put("password", st.osPass))
            token = r.optString("token").takeIf { it.isNotEmpty() }
            r.optString("base_url").takeIf { it.isNotEmpty() }?.let { baseUrl = "https://$it/api/v1/" }
        } catch (e: OsException) {
            // bez přihlášení se stahuje anonymně (menší denní limit)
        }
    }

    /** Stáhne titulky (SRT) jako bajty. */
    suspend fun download(ctx: Context, fileId: Long): ByteArray = withContext(Dispatchers.IO) {
        login(ctx)
        val r = req(ctx, baseUrl + "download", JSONObject().put("file_id", fileId), token)
        val link = r.optString("link")
        if (link.isEmpty()) throw OsException("OpenSubtitles nevrátil odkaz ke stažení.")
        http.newCall(Request.Builder().url(link).header("User-Agent", "PvSCinema v1").build()).execute().use { x ->
            if (!x.isSuccessful) throw OsException("Titulky se nepodařilo stáhnout.")
            x.body?.bytes() ?: throw OsException("Titulky se nepodařilo stáhnout.")
        }
    }
}

/** Nastavení OpenSubtitles v Účtu: API klíč, volitelné přihlášení, jazyky a uvedení zdroje. */
@Composable
fun OpenSubtitlesSettings() {
    val ctx = LocalContext.current
    val st = remember { Storage(ctx) }
    val cs = MaterialTheme.colorScheme
    var key by remember { mutableStateOf(st.osKey) }
    var user by remember { mutableStateOf(st.osUser) }
    var pass by remember { mutableStateOf(st.osPass) }
    var langs by remember { mutableStateOf(st.osLangs.ifEmpty { "cs,sk" }) }
    var saved by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "Když nejsou titulky na Webshare, můžeš je hledat na OpenSubtitles.com. Potřebuješ vlastní API klíč " +
                "(zdarma po registraci na opensubtitles.com → Consumers). Přihlášení je nepovinné, dává víc stažení denně.",
            style = MaterialTheme.typography.bodyMedium,
        )
        TvOutlinedTextField(
            value = key, onValueChange = { key = it.trim(); saved = false }, singleLine = true,
            label = { Text("API klíč") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
        )
        TvOutlinedTextField(
            value = user, onValueChange = { user = it.trim(); saved = false }, singleLine = true,
            label = { Text("Uživatelské jméno (nepovinné)") }, modifier = Modifier.fillMaxWidth(),
        )
        TvOutlinedTextField(
            value = pass, onValueChange = { pass = it; saved = false }, singleLine = true,
            label = { Text("Heslo (nepovinné)") }, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(),
        )
        TvOutlinedTextField(
            value = langs, onValueChange = { langs = it; saved = false }, singleLine = true,
            label = { Text("Jazyky titulků (kódy, čárkou)") }, modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { st.osKey = key; st.osUser = user; st.osPass = pass; st.osLangs = langs; saved = true },
            modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50)),
        ) { Text(if (saved) "Uloženo ✔" else "Uložit") }
        OutlinedButton(
            onClick = {
                ctx.startActivity(
                    android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(OpenSubtitles.SITE))
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            },
            modifier = Modifier.fillMaxWidth().focusRing(RoundedCornerShape(50)),
        ) { Text("OpenSubtitles.com") }
        Text(OpenSubtitles.CREDIT, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

package cz.sperlich.webshare

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

/** Hlasový příkaz rozpoznaný z české věty. */
sealed class VoiceCmd {
    data class Search(val query: String, val play: Boolean, val tv: Boolean?) : VoiceCmd()
    object Pause : VoiceCmd()
    object Resume : VoiceCmd()
    data class Seek(val deltaMs: Long) : VoiceCmd()
    data class Volume(val up: Boolean) : VoiceCmd()
    object Stop : VoiceCmd()
}

object Voice {
    private val NUM_WORDS = mapOf(
        "jednu" to 1, "jedna" to 1, "jeden" to 1, "dve" to 2, "dva" to 2, "tri" to 3, "ctyri" to 4, "pet" to 5,
        "sest" to 6, "sedm" to 7, "osm" to 8, "devet" to 9, "deset" to 10, "patnact" to 15, "dvacet" to 20,
        "tricet" to 30, "ctyricet" to 40, "padesat" to 50, "pul" to 0,
    )

    private val SEARCH_VERB = Regex("^(najdi|najít|najit|hledej|vyhledej|vyhledat|hledat)\\s+", RegexOption.IGNORE_CASE)
    private val PLAY_VERB = Regex("^(pusť|pust|pusťte|přehraj|prehraj|spusť|spust|zahraj|dej)\\s+(mi\\s+)?", RegexOption.IGNORE_CASE)
    private val ON_TV = Regex("\\s+(na|v|ve|do)\\s+(televizi|televize|televizor|tv|telku|televizoru)\\b.*$", RegexOption.IGNORE_CASE)
    private val ON_PHONE = Regex("\\s+(na|v|ve)\\s+(telefonu|mobilu|telefon|mobil)\\b.*$", RegexOption.IGNORE_CASE)

    fun parse(raw: String): VoiceCmd? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        val n = NameParser.stripDiacritics(text).lowercase()

        // Ovládání přehrávání
        if (Regex("^(pauza|pauzu|pozastav|zastav|stop|pockej)\\b").containsMatchIn(n) && n.split(" ").size <= 3) return VoiceCmd.Pause
        if (Regex("^(pokracuj|hraj|play|pust to|pust dal|dal|spust to)\\b").containsMatchIn(n) && n.split(" ").size <= 3) return VoiceCmd.Resume
        if (Regex("^(vypni|konec|ukonci|zavri)\\b").containsMatchIn(n)) return VoiceCmd.Stop
        if (Regex("(hlasit|zesil|nahlas|pridej zvuk)").containsMatchIn(n)) return VoiceCmd.Volume(true)
        if (Regex("(tisej|ztlum|zeslab|uber zvuk|potichu)").containsMatchIn(n)) return VoiceCmd.Volume(false)
        if (Regex("^(pretoc|posun|preskoc|dopredu|zpet|vrat|dozadu|skoc)").containsMatchIn(n)) {
            val back = Regex("(zpet|vrat|dozadu)").containsMatchIn(n)
            val numMatch = Regex("(\\d+)").find(n)?.value?.toIntOrNull()
                ?: n.split(" ").firstNotNullOfOrNull { NUM_WORDS[it] }
            val minutes = Regex("minut").containsMatchIn(n)
            val half = Regex("\\bpul\\b").containsMatchIn(n)
            var ms = when {
                numMatch != null && numMatch > 0 -> numMatch * (if (minutes) 60_000L else 1_000L)
                half && minutes -> 30_000L
                minutes -> 60_000L
                else -> 30_000L
            }
            if (half && numMatch != null && numMatch > 0 && minutes) ms += 30_000L
            return VoiceCmd.Seek(if (back) -ms else ms)
        }

        // Hledání a přehrání
        var q = text
        var play = false
        var tv: Boolean? = null
        SEARCH_VERB.find(q)?.let { q = q.substring(it.range.last + 1) }
        PLAY_VERB.find(q)?.let {
            q = q.substring(it.range.last + 1)
            play = true
        }
        ON_TV.find(q)?.let {
            q = q.substring(0, it.range.first)
            tv = true
        }
        ON_PHONE.find(q)?.let {
            q = q.substring(0, it.range.first)
            tv = false
        }
        q = q.replace(Regex("^(film|seriál|serial|pohádku|pohadku|pohádka|pohadka)\\s+", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', ',', '!', '?')
        if (q.isEmpty()) return null
        return VoiceCmd.Search(q, play, tv)
    }
}

/** Spustí hlasové zadávání Google (čeština) a vrátí rozpoznaný text. */
@Composable
fun rememberVoiceInput(prompt: String, onText: (String) -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.let(onText)
        }
    }
    return {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "cs-CZ")
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "cs-CZ")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        try {
            launcher.launch(i)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(ctx, "Hlasové zadávání není v telefonu k dispozici (chybí aplikace Google).", Toast.LENGTH_LONG).show()
        }
    }
}

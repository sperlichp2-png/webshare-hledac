package cz.sperlich.webshare

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import java.util.concurrent.Executors

/**
 * Řada „Pokračovat ve sledování“ na ploše Android TV (od Androidu 8). Drží se podle rozkoukaných v appce,
 * jen pro právě zapnutý profil. Obsah pro dospělé se do rozkoukaných nedostane, takže ani sem.
 */
object WatchNext {
    const val ACTION = "cz.sperlich.webshare.POKRACOVAT"
    const val EXTRA_KEY = "klic"
    const val EXTRA_PROFILE = "profil"
    private const val MAX = 8
    private val worker = Executors.newSingleThreadExecutor()

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("plocha", Context.MODE_PRIVATE)
    fun supported(ctx: Context) = Build.VERSION.SDK_INT >= 26 && isTvDevice(ctx)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("zapnuto", true)
    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("zapnuto", on).apply()
        update(ctx)
    }

    /** Přepíše řadu podle rozkoukaných. Na pozadí, chyba nikdy nevadí (některé launchery řadu nemají). */
    fun update(ctx: Context) {
        if (!supported(ctx)) return
        val app = ctx.applicationContext
        worker.execute {
            try {
                if (Build.VERSION.SDK_INT >= 26) write(app)
            } catch (e: Exception) {
                android.util.Log.w("WatchNext", "Řadu na ploše se nepodařilo zapsat: ${e.message}")
            }
        }
    }

    /** Co na plochu patří: ID řádku je klíč titulu. */
    fun wanted(ctx: Context): List<Watch> = if (!enabled(ctx)) emptyList()
    else WatchStore.list(ctx).filter { !Private.looksPrivate(it) && (it.done || it.pos > 0) }.take(MAX)

    fun intent(ctx: Context, w: Watch): Intent = Intent(ctx, MainActivity::class.java).setAction(ACTION)
        .putExtra(EXTRA_KEY, w.key).putExtra(EXTRA_PROFILE, Profile.current(ctx).id)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    @RequiresApi(26)
    private fun write(ctx: Context) {
        val uri = TvContract.WatchNextPrograms.CONTENT_URI
        val profile = Profile.current(ctx).id
        val want = wanted(ctx).associateBy { "$profile|${it.key}" }
        val have = HashMap<String, Triple<Long, Boolean, Long>>()
        ctx.contentResolver.query(
            uri, arrayOf("_id", TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, TvContract.WatchNextPrograms.COLUMN_BROWSABLE, TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS),
            null, null, null,
        )?.use { c -> while (c.moveToNext()) have[c.getString(1) ?: "?${c.getLong(0)}"] = Triple(c.getLong(0), c.getInt(2) == 1, c.getLong(3)) }
        have.filterKeys { it !in want }.values.forEach { ctx.contentResolver.delete(ContentUris.withAppendedId(uri, it.first), null, null) }
        want.forEach { (id, w) ->
            val old = have[id]
            // Co uživatel z plochy sám odebral, se vrátí, až když se na to znovu podívá.
            if (old != null && (w.time <= old.third)) return@forEach
            val v = values(ctx, id, w)
            if (old != null && old.second) ctx.contentResolver.update(ContentUris.withAppendedId(uri, old.first), v, null, null)
            else {
                old?.let { ctx.contentResolver.delete(ContentUris.withAppendedId(uri, it.first), null, null) }
                ctx.contentResolver.insert(uri, v)
            }
        }
    }

    @RequiresApi(26)
    private fun values(ctx: Context, id: String, w: Watch) = ContentValues().apply {
        val art = ArtStore.get(ctx, w.key)
        val ep = w.episode
        put(TvContract.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID, id)
        put(TvContract.WatchNextPrograms.COLUMN_TYPE, if (ep != null) TvContract.PreviewPrograms.TYPE_TV_EPISODE else TvContract.PreviewPrograms.TYPE_MOVIE)
        put(
            TvContract.WatchNextPrograms.COLUMN_WATCH_NEXT_TYPE,
            if (w.done) TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_NEXT else TvContract.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE,
        )
        put(TvContract.WatchNextPrograms.COLUMN_TITLE, art?.title.orEmpty().ifEmpty { w.showTitle })
        if (ep != null) {
            put(TvContract.WatchNextPrograms.COLUMN_SEASON_DISPLAY_NUMBER, ep.first.toString())
            put(TvContract.WatchNextPrograms.COLUMN_EPISODE_DISPLAY_NUMBER, (if (w.done) ep.second + 1 else ep.second).toString())
        }
        put(TvContract.WatchNextPrograms.COLUMN_SHORT_DESCRIPTION, if (w.done) "Další díl" else watchLine(w))
        art?.backdrop.orEmpty().ifEmpty { w.img }.takeIf { it.isNotEmpty() }?.let {
            put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_URI, Uri.parse(it).toString())
            put(TvContract.WatchNextPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, TvContract.PreviewPrograms.ASPECT_RATIO_16_9)
        }
        if (!w.done && w.dur > 0) {
            put(TvContract.WatchNextPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS, w.pos.toInt())
            put(TvContract.WatchNextPrograms.COLUMN_DURATION_MILLIS, w.dur.toInt())
        }
        put(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS, w.time)
        put(TvContract.WatchNextPrograms.COLUMN_INTENT_URI, intent(ctx, w).toUri(Intent.URI_INTENT_SCHEME))
    }
}

/** Názvy a obrázky titulů uložené i mimo spuštěnou appku (plocha televize). */
object ArtStore {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("obrazky_titulu", Context.MODE_PRIVATE)

    fun put(ctx: Context, key: String, a: Art) {
        val old = prefs(ctx).getString(key, null)
        val new = org.json.JSONObject().put("t", a.title).put("b", a.backdrop).put("p", a.poster).toString()
        if (old == new) return
        val e = prefs(ctx).edit()
        if (prefs(ctx).all.size > 500) e.clear()
        e.putString(key, new).apply()
    }

    fun get(ctx: Context, key: String): Art? = prefs(ctx).getString(key, null)?.let {
        try { org.json.JSONObject(it).let { o -> Art(o.optString("p"), o.optString("b"), "", null, o.optString("t")) } } catch (e: Exception) { null }
    }
}

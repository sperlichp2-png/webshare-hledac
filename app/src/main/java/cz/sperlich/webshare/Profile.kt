package cz.sperlich.webshare

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.compose.runtime.mutableIntStateOf

/**
 * Profil diváka. Každý má vlastní rozkoukané, historii, viděné, oblíbené a pozice; účet, klíče a vzhled jsou společné.
 * Dospělí mají úložiště beze jména, takže všechno z dřívějších verzí jim zůstane.
 */
enum class Profile(val id: String, val suffix: String, val title: String) {
    DOSPELI("", "", "Dospělí"),
    DETI("deti", "_deti", "Děti");

    /** Context pevně svázaný s profilem (přehrávání, synchronizace, kontrola na pozadí). */
    private class Fixed(ctx: Context, val profile: Profile) : ContextWrapper(ctx)

    companion object {
        private val version = mutableIntStateOf(0)
        private fun prefs(ctx: Context) = ctx.getSharedPreferences("profil", Context.MODE_PRIVATE)

        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: DOSPELI

        fun current(ctx: Context): Profile {
            if (ctx is Fixed) return ctx.profile
            version.intValue // po přepnutí se obrazovky překreslí
            return of(prefs(ctx).getString("profil", ""))
        }

        fun kidsUsed(ctx: Context) = prefs(ctx).getBoolean("deti_pouzito", false)
        fun kids(ctx: Context) = current(ctx) == DETI

        fun set(ctx: Context, p: Profile) {
            prefs(ctx).edit().putString("profil", p.id).apply { if (p == DETI) putBoolean("deti_pouzito", true) }.commit()
            version.intValue++
        }

        fun fix(ctx: Context, p: Profile): Context = Fixed(ctx, p)

        /** Úložiště patřící profilu. */
        fun store(ctx: Context, name: String): SharedPreferences = ctx.getSharedPreferences(name + current(ctx).suffix, Context.MODE_PRIVATE)
        fun key(ctx: Context, name: String) = name + current(ctx).suffix
        fun positions(ctx: Context) = store(ctx, "pozice")
    }
}

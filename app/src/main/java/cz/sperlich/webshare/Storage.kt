package cz.sperlich.webshare

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Uložená data: přihlašovací token (šifrovaně), historie hledání, oblíbené soubory. Heslo se neukládá. */
class Storage(private val ctx: Context) {
    /** Klíč patřící zapnutému profilu. */
    private fun k(name: String) = Profile.key(ctx, name)

    private val prefs: SharedPreferences = ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE)

    private val secure: SharedPreferences by lazy { secureOf(ctx) }

    val token: String get() = secure.getString("token", "") ?: ""
    val username: String get() = secure.getString("user", "") ?: ""

    fun saveLogin(user: String, token: String) {
        secure.edit().putString("user", user).putString("token", token).apply()
    }

    var tmdbKey: String
        get() = secure.getString("tmdb_key", "") ?: ""
        set(v) {
            secure.edit().putString("tmdb_key", v).apply()
        }

    var osKey: String
        get() = secure.getString("os_key", "") ?: ""
        set(v) { secure.edit().putString("os_key", v).apply() }
    var osUser: String
        get() = secure.getString("os_user", "") ?: ""
        set(v) { secure.edit().putString("os_user", v).apply() }
    var osPass: String
        get() = secure.getString("os_pass", "") ?: ""
        set(v) { secure.edit().putString("os_pass", v).apply() }
    var osLangs: String
        get() = secure.getString("os_langs", "cs,sk") ?: "cs,sk"
        set(v) { secure.edit().putString("os_langs", v).apply() }

    /** Vlastní stanice. Adresy IPTV v sobě mívají jméno a heslo, proto šifrovaně. */
    var stations: String
        get() = secure.getString("stanice", "[]") ?: "[]"
        set(v) { secure.edit().putString("stanice", v).apply() }

    /** Heslo k disku v síti. null = smazat. */
    fun diskPass(id: String): String = secure.getString("disk_$id", "") ?: ""
    fun setDiskPass(id: String, pass: String?) { secure.edit().apply { if (pass == null) remove("disk_$id") else putString("disk_$id", pass) }.apply() }

    /** Celé šifrované úložiště, jen pro převzetí novou appkou. */
    fun pack(): JSONObject = Backup.pack(secure)
    fun unpack(o: JSONObject) = Backup.unpack(o, secure.edit())

    /** Klíč správce k serveru se žádostmi o přístup (jen na zařízení správce). */
    var adminKey: String
        get() = secure.getString("admin_key", "") ?: ""
        set(v) {
            secure.edit().putString("admin_key", v).apply()
        }

    fun clearLogin() {
        secure.edit().remove("token").apply()
    }

    val deviceUuid: String
        get() {
            val existing = prefs.getString("device_uuid", null)
            if (!existing.isNullOrEmpty()) return existing
            val id = UUID.randomUUID().toString()
            prefs.edit().putString("device_uuid", id).apply()
            return id
        }

    /** Otisk PINu pro 18+ (prázdný = PIN není nastavený a obsah pro dospělé je vypnutý). */
    var pinHash: String
        get() = prefs.getString("pin18", "") ?: ""
        set(v) { prefs.edit().putString("pin18", v).apply() }

    fun checkPin(pin: String) = pinHash.isNotEmpty() && hashPin(pin) == pinHash

    fun setPin(pin: String) { pinHash = hashPin(pin) }

    /** 18+ se odemyká PINem jen na čas, pak se samo zamkne. */
    var showAdult: Boolean
        get() = pinHash.isNotEmpty() && System.currentTimeMillis() < adultUntil
        set(v) { adultUntil = if (v) System.currentTimeMillis() + ADULT_MS else 0L }

    companion object {
        private var secured: Pair<Context, SharedPreferences>? = null

        /** Šifrované úložiště se otevírá pomalu (klíč v Keystore), proto jen jednou za běh aplikace. */
        @Synchronized
        private fun secureOf(c: Context): SharedPreferences {
            val ctx = c.applicationContext ?: c
            secured?.let { if (it.first === ctx) return it.second }
            val p = try {
                val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
                EncryptedSharedPreferences.create(
                    ctx, "ucet", key,
                    EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                    EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                )
            } catch (e: Exception) {
                ctx.getSharedPreferences("ucet_zaloha", Context.MODE_PRIVATE)
            }
            secured = ctx to p
            return p
        }

        /** Je právě odemčené 18+? */
        val adultUnlocked: Boolean get() = System.currentTimeMillis() < adultUntil

        fun favOf(o: JSONObject) = WsFile(
            ident = o.optString("ident"), name = o.optString("name"), type = o.optString("type"), size = o.optLong("size"),
            img = o.optString("img"), positive = o.optInt("pos"), negative = o.optInt("neg"), password = o.optBoolean("pw"),
            adult = o.optBoolean("adult"), folder = o.optString("folder"),
        )

        fun favJson(f: WsFile): JSONObject = JSONObject()
            .put("ident", f.ident).put("name", f.name).put("type", f.type).put("size", f.size)
            .put("img", f.img).put("pos", f.positive).put("neg", f.negative).put("pw", f.password)
            .put("adult", f.adult).put("folder", f.folder)

        private const val ADULT_MS = 2 * 3600_000L
        @Volatile private var adultUntil = 0L
        fun hashPin(pin: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest("pvs18:$pin".toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** 0 = podle systému, 1 = světlý, 2 = tmavý */
    var themeMode: Int
        get() = prefs.getInt("motiv2", 2)
        set(v) {
            prefs.edit().putInt("motiv2", v).apply()
        }

    var dynamicColor: Boolean
        get() = prefs.getBoolean("barvy_tapeta2", false)
        set(v) {
            prefs.edit().putBoolean("barvy_tapeta2", v).apply()
        }

    // ---------- složky oblíbených ----------
    fun folders(): List<String> {
        val arr = JSONArray(prefs.getString(k("slozky"), "[]") ?: "[]")
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    fun saveFolders(list: List<String>) {
        prefs.edit().putString(k("slozky"), JSONArray(list).toString()).apply()
    }

    var onlyAvailable: Boolean
        get() = prefs.getBoolean("jen_dostupne", true)
        set(v) {
            prefs.edit().putBoolean("jen_dostupne", v).apply()
        }

    // ---------- historie ----------
    fun history(): List<String> {
        val arr = JSONArray(prefs.getString(k("historie"), "[]") ?: "[]")
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    fun addHistory(q: String): List<String> {
        val list = (listOf(q) + history().filter { !it.equals(q, ignoreCase = true) }).take(25)
        prefs.edit().putString(k("historie"), JSONArray(list).toString()).apply()
        return list
    }

    fun removeHistory(q: String): List<String> {
        val list = history().filter { it != q }
        prefs.edit().putString(k("historie"), JSONArray(list).toString()).apply()
        return list
    }

    fun clearHistory() {
        prefs.edit().remove(k("historie")).apply()
    }

    // ---------- oblíbené ----------
    fun favorites(): List<WsFile> {
        val arr = JSONArray(prefs.getString(k("oblibene"), "[]") ?: "[]")
        return List(arr.length()) { i -> favOf(arr.getJSONObject(i)) }.filter { it.ident.isNotEmpty() }
    }

    fun saveFavorites(list: List<WsFile>) {
        val arr = JSONArray()
        list.forEach { arr.put(favJson(it)) }
        prefs.edit().putString(k("oblibene"), arr.toString()).apply()
    }
}

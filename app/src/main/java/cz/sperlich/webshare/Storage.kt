package cz.sperlich.webshare

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Uložená data: přihlašovací token (šifrovaně), historie hledání, oblíbené soubory. Heslo se neukládá. */
class Storage(ctx: Context) {
    private val prefs: SharedPreferences = ctx.getSharedPreferences("nastaveni", Context.MODE_PRIVATE)

    private val secure: SharedPreferences = try {
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        EncryptedSharedPreferences.create(
            ctx, "ucet", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    } catch (e: Exception) {
        ctx.getSharedPreferences("ucet_zaloha", Context.MODE_PRIVATE)
    }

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

    var showAdult: Boolean
        get() = prefs.getBoolean("zobrazit_erotiku", true)
        set(v) {
            prefs.edit().putBoolean("zobrazit_erotiku", v).apply()
        }

    /** 0 = podle systému, 1 = světlý, 2 = tmavý */
    var themeMode: Int
        get() = prefs.getInt("motiv", 0)
        set(v) {
            prefs.edit().putInt("motiv", v).apply()
        }

    var dynamicColor: Boolean
        get() = prefs.getBoolean("barvy_tapeta", true)
        set(v) {
            prefs.edit().putBoolean("barvy_tapeta", v).apply()
        }

    // ---------- složky oblíbených ----------
    fun folders(): List<String> {
        val arr = JSONArray(prefs.getString("slozky", "[]") ?: "[]")
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    fun saveFolders(list: List<String>) {
        prefs.edit().putString("slozky", JSONArray(list).toString()).apply()
    }

    var onlyAvailable: Boolean
        get() = prefs.getBoolean("jen_dostupne", true)
        set(v) {
            prefs.edit().putBoolean("jen_dostupne", v).apply()
        }

    // ---------- historie ----------
    fun history(): List<String> {
        val arr = JSONArray(prefs.getString("historie", "[]") ?: "[]")
        return List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }

    fun addHistory(q: String): List<String> {
        val list = (listOf(q) + history().filter { !it.equals(q, ignoreCase = true) }).take(25)
        prefs.edit().putString("historie", JSONArray(list).toString()).apply()
        return list
    }

    fun removeHistory(q: String): List<String> {
        val list = history().filter { it != q }
        prefs.edit().putString("historie", JSONArray(list).toString()).apply()
        return list
    }

    fun clearHistory() {
        prefs.edit().remove("historie").apply()
    }

    // ---------- oblíbené ----------
    fun favorites(): List<WsFile> {
        val arr = JSONArray(prefs.getString("oblibene", "[]") ?: "[]")
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            WsFile(
                ident = o.optString("ident"),
                name = o.optString("name"),
                type = o.optString("type"),
                size = o.optLong("size"),
                img = o.optString("img"),
                positive = o.optInt("pos"),
                negative = o.optInt("neg"),
                password = o.optBoolean("pw"),
                adult = o.optBoolean("adult"),
                folder = o.optString("folder"),
            )
        }.filter { it.ident.isNotEmpty() }
    }

    fun saveFavorites(list: List<WsFile>) {
        val arr = JSONArray()
        list.forEach { f ->
            arr.put(
                JSONObject()
                    .put("ident", f.ident).put("name", f.name).put("type", f.type).put("size", f.size)
                    .put("img", f.img).put("pos", f.positive).put("neg", f.negative).put("pw", f.password)
                    .put("adult", f.adult).put("folder", f.folder)
            )
        }
        prefs.edit().putString("oblibene", arr.toString()).apply()
    }
}

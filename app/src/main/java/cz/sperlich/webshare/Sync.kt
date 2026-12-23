package cz.sperlich.webshare

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * Společné viděné, oblíbené a rozkoukané v telefonu i v televizi (jen v domácí síti, mezi spárovanými zařízeními).
 * Každá položka má čas poslední změny, platí novější. Smazání se pamatuje taky, aby se položka nevrátila.
 * Obsah pro dospělé se nesynchronizuje.
 */
object Sync {
    private const val FAV = "fav"
    private const val TIT = "tit"
    private const val DIR = "slo"
    private const val SEEN = "vid"
    private const val WAT = "wat"
    private const val HIS = "his"
    private const val HLI = "hli"
    private val KINDS = listOf(FAV, TIT, DIR, SEEN, WAT, HIS, HLI)
    private const val KEEP_DELETED = 90L * 24 * 3600 * 1000

    /** Po převzetí změn se zvýší, obrazovky si znovu načtou seznamy. */
    var version by mutableIntStateOf(0)

    private data class Entry(val t: Long, val v: String?)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("synchronizace", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("zapnuto", true)
    fun setEnabled(ctx: Context, on: Boolean) = prefs(ctx).edit().putBoolean("zapnuto", on).apply()

    private fun adult(f: WsFile) = f.adult || NameParser.looksAdult(f.name)

    /** Co je teď v zařízení: druh → (id → obsah). */
    private fun current(ctx: Context): Map<String, Map<String, String>> {
        val st = Storage(ctx)
        return mapOf(
            FAV to st.favorites().filter { !adult(it) }.associate { it.ident to Storage.favJson(it).toString() },
            TIT to FavTitles.read(ctx).filter { !it.adult }.associate { it.key to FavTitles.json(it).toString() },
            HLI to Hlidac.read(ctx).associate { it.key to FavTitles.json(it).toString() },
            DIR to st.folders().associateWith { it },
            SEEN to Watched.raw(ctx).associateWith { "1" },
            HIS to WatchHistory.read(ctx).associate { it.ident to WatchStore.json(it).toString() },
            WAT to WatchStore.list(ctx).associate { it.key to WatchStore.json(it).toString() },
        )
    }

    private fun load(ctx: Context): MutableMap<String, MutableMap<String, Entry>> = parse(
        try { JSONObject(prefs(ctx).getString(Profile.key(ctx, "stav"), "{}") ?: "{}") } catch (e: Exception) { JSONObject() }
    )

    private fun parse(o: JSONObject): MutableMap<String, MutableMap<String, Entry>> {
        val out = HashMap<String, MutableMap<String, Entry>>()
        for (k in KINDS) {
            val m = HashMap<String, Entry>()
            o.optJSONObject(k)?.let { g ->
                for (id in g.keys()) g.optJSONObject(id)?.let { e -> m[id] = Entry(e.optLong("t"), if (e.has("v")) e.optString("v") else null) }
            }
            out[k] = m
        }
        return out
    }

    private fun dump(s: Map<String, Map<String, Entry>>) = JSONObject().apply {
        s.forEach { (k, m) ->
            put(k, JSONObject().apply { m.forEach { (id, e) -> put(id, JSONObject().put("t", e.t).apply { if (e.v != null) put("v", e.v) }) } })
        }
    }

    /** Porovná uložený stav se skutečností a změnám přidělí čas. */
    private fun refresh(ctx: Context): MutableMap<String, MutableMap<String, Entry>> {
        val snap = load(ctx)
        val now = System.currentTimeMillis()
        current(ctx).forEach { (k, cur) ->
            val m = snap.getValue(k)
            cur.forEach { (id, v) ->
                if (m[id]?.v != v) m[id] = Entry(if (k == WAT || k == HIS) JSONObject(v).optLong("t", now).coerceAtMost(now) else now, v)
            }
            m.keys.toList().forEach { id -> if (id !in cur && m[id]?.v != null) m[id] = Entry(now, null) }
            m.entries.removeAll { it.value.v == null && now - it.value.t > KEEP_DELETED }
        }
        return snap
    }

    private fun store(ctx: Context, s: Map<String, Map<String, Entry>>) {
        prefs(ctx).edit().putString(Profile.key(ctx, "stav"), dump(s).toString()).apply()
    }

    /** Oba profily; dětský je zvlášť pod „deti“, takže mu starší verze appky nerozumí a nic si nesmíchá. */
    @Synchronized
    fun export(ctx: Context): JSONObject =
        exportOne(Profile.fix(ctx, Profile.DOSPELI)).put("deti", exportOne(Profile.fix(ctx, Profile.DETI)))

    @Synchronized
    fun merge(ctx: Context, remote: JSONObject): JSONObject =
        mergeOne(Profile.fix(ctx, Profile.DOSPELI), remote)
            .put("deti", mergeOne(Profile.fix(ctx, Profile.DETI), remote.optJSONObject("deti") ?: JSONObject()))

    private fun exportOne(ctx: Context): JSONObject {
        val s = refresh(ctx)
        store(ctx, s)
        return dump(s)
    }

    /** Převezme stav z druhého zařízení. Vrací výsledný stav. */
    private fun mergeOne(ctx: Context, remote: JSONObject): JSONObject {
        val s = refresh(ctx)
        val other = parse(remote)
        val limit = System.currentTimeMillis() + 60_000 // hodiny druhého zařízení můžou jít napřed
        val changed = HashSet<String>()
        for (k in KINDS) {
            val m = s.getValue(k)
            other.getValue(k).forEach { (id, e) ->
                val mine = m[id]
                val t = e.t.coerceAtMost(limit)
                if (mine == null || t > mine.t) {
                    if (mine?.v != e.v) changed.add(k)
                    m[id] = Entry(t, e.v)
                }
            }
        }
        if (changed.isNotEmpty()) apply(ctx, s, changed)
        // Uložit přesně to, co je teď v zařízení, ať se stejný obsah nehlásí znovu jako změna.
        val cur = current(ctx)
        for (k in changed) s.getValue(k).let { m -> cur.getValue(k).forEach { (id, v) -> m[id]?.let { m[id] = Entry(it.t, v) } } }
        store(ctx, s)
        if (changed.isNotEmpty()) android.os.Handler(android.os.Looper.getMainLooper()).post { version++ }
        return dump(s)
    }

    /** Pořadí zůstane, nové položky přijdou na začátek podle času. */
    private fun <T> ordered(now: List<T>, m: Map<String, Entry>, id: (T) -> String, make: (String) -> T?): List<T> {
        val kept = now.filter { m[id(it)]?.v != null }.mapNotNull { make(m.getValue(id(it)).v!!) }
        val have = now.map(id).toSet()
        val fresh = m.entries.filter { it.value.v != null && it.key !in have }.sortedByDescending { it.value.t }.mapNotNull { make(it.value.v!!) }
        return fresh + kept
    }

    private fun obj(v: String) = try { JSONObject(v) } catch (e: Exception) { null }

    private fun apply(ctx: Context, s: Map<String, Map<String, Entry>>, kinds: Set<String>) {
        val st = Storage(ctx)
        if (DIR in kinds) st.saveFolders(ordered(st.folders(), s.getValue(DIR), { it }) { it })
        if (FAV in kinds) {
            val (hidden, normal) = st.favorites().partition { adult(it) }
            st.saveFavorites(ordered(normal, s.getValue(FAV), { it.ident }) { v -> obj(v)?.let { Storage.favOf(it) } } + hidden)
        }
        if (TIT in kinds) {
            val (hidden, normal) = FavTitles.read(ctx).partition { it.adult }
            FavTitles.save(ctx, ordered(normal, s.getValue(TIT), { it.key }) { v -> obj(v)?.let { FavTitles.of(it) } } + hidden)
        }
        if (HLI in kinds) Hlidac.save(ctx, ordered(Hlidac.read(ctx), s.getValue(HLI), { it.key }) { v -> obj(v)?.let { FavTitles.of(it) } })
        if (SEEN in kinds) Watched.replace(ctx, s.getValue(SEEN).filterValues { it.v != null }.keys.toSet())
        if (HIS in kinds) WatchHistory.save(ctx, s.getValue(HIS).values.mapNotNull { it.v }.mapNotNull { obj(it) }.map { WatchStore.of(it) })
        if (WAT in kinds) {
            val list = s.getValue(WAT).values.mapNotNull { it.v }.mapNotNull { obj(it) }.map { WatchStore.of(it) }.sortedByDescending { it.time }
            WatchStore.save(ctx, list)
            val pos = Profile.positions(ctx).edit()
            list.forEach { w -> if (w.done) pos.remove(w.ident) else if (w.pos > 0) pos.putLong(w.ident, w.pos) }
            pos.apply()
        }
    }

    /** Telefon: vymění si stav s televizí. Volat na pozadí i opakovaně, nic nezobrazuje. */
    suspend fun withTv(ctx: Context, t: TvTarget): Boolean {
        if (!enabled(ctx) || !Pairing.paired(ctx)) return false
        val mine = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { export(ctx) }
        val r = TvLink.call(t, "/state", JSONObject().put("state", mine)) ?: return false
        val theirs = r.optJSONObject("state") ?: return false
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { merge(ctx, theirs) }
        return true
    }
}

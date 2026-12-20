package cz.sperlich.webshare

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class TmdbException(message: String) : Exception(message)

data class TmdbItem(
    val id: Int,
    val type: String, // "movie" nebo "tv"
    val title: String,
    val original: String,
    val year: String,
    val overview: String,
    val poster: String,
    val backdrop: String,
    val rating: Double,
    val votes: Int,
    val genres: List<String>,
)

data class ChartDef(val id: String, val label: String, val emoji: String, val movieOnly: Boolean = false)

/** Klient pro TMDB (themoviedb.org) – české názvy, plakáty, hodnocení. Stejné seznamy jako v Kodi doplňku. */
class Tmdb(private val key: String) {
    companion object {
        private const val API = "https://api.themoviedb.org/3/"
        private const val IMG = "https://image.tmdb.org/t/p/"
        private const val XMAS_KW = "207317"
        private const val TTL = 6 * 3600 * 1000L
        private val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        val MOVIE_GENRES = listOf(
            28 to "Akční", 12 to "Dobrodružný", 16 to "Animovaný", 35 to "Komedie", 80 to "Krimi",
            99 to "Dokumentární", 18 to "Drama", 10751 to "Rodinný", 14 to "Fantasy", 36 to "Historický",
            27 to "Horor", 10402 to "Hudební", 9648 to "Mysteriózní", 10749 to "Romantický", 878 to "Sci-Fi",
            53 to "Thriller", 10752 to "Válečný", 37 to "Western",
        )
        val TV_GENRES = listOf(
            10759 to "Akční a dobrodružný", 16 to "Animovaný", 35 to "Komedie", 80 to "Krimi", 99 to "Dokumentární",
            18 to "Drama", 10751 to "Rodinný", 10762 to "Pro děti", 9648 to "Mysteriózní", 10764 to "Reality",
            10765 to "Sci-Fi a fantasy", 10768 to "Válečný a politický", 37 to "Western",
        )
        private val GENRE_NAMES = (MOVIE_GENRES + TV_GENRES).toMap()

        val CHARTS = listOf(
            ChartDef("trending", "Trendy týdne", "🔥"),
            ChartDef("popular", "Populární", "⭐"),
            ChartDef("top", "Nejlépe hodnocené", "🏆"),
            ChartDef("news", "Novinky", "🆕"),
            ChartDef("tips", "Tipy (7+)", "👍"),
            ChartDef("kids", "Pro děti", "🧸"),
            ChartDef("genre", "Podle žánru", "🎭"),
            ChartDef("xmas", "Vánoční", "🎄"),
            ChartDef("pohadky", "České pohádky", "👑", movieOnly = true),
            ChartDef("xmas_cz", "České vánoční", "🔔", movieOnly = true),
        )

        fun img(path: String, size: String) = if (path.isEmpty()) "" else IMG + size + path
    }

    private val cache = ConcurrentHashMap<String, Pair<Long, JSONObject>>()

    private fun JSONObject.str(k: String): String = if (isNull(k)) "" else optString(k, "")

    fun get(path: String, params: Map<String, String>): JSONObject {
        if (key.isBlank()) throw TmdbException("Chybí API klíč TMDB")
        val all = (params + ("language" to "cs-CZ")).filterValues { it.isNotEmpty() }.toSortedMap()
        val ck = path + "?" + all.entries.joinToString("&") { "${it.key}=${it.value}" }
        cache[ck]?.let { (ts, data) -> if (System.currentTimeMillis() - ts < TTL) return data }

        val v4 = key.startsWith("eyJ")
        val url = (API + path).toHttpUrl().newBuilder().apply {
            all.forEach { (k, v) -> addQueryParameter(k, v) }
            if (!v4) addQueryParameter("api_key", key)
        }.build()
        val req = Request.Builder().url(url).header("Accept", "application/json").apply {
            if (v4) header("Authorization", "Bearer $key")
        }.build()
        val body = try {
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401) throw TmdbException("TMDB odmítl API klíč. Zkontroluj ho (Účet → TMDB).")
                if (!resp.isSuccessful) throw TmdbException("TMDB chyba ${resp.code}")
                resp.body?.string() ?: ""
            }
        } catch (e: TmdbException) {
            throw e
        } catch (e: Exception) {
            throw TmdbException("TMDB není dostupné. Zkontroluj internet.")
        }
        val json = try {
            JSONObject(body)
        } catch (e: Exception) {
            throw TmdbException("TMDB vrátilo neočekávanou odpověď")
        }
        cache[ck] = System.currentTimeMillis() to json
        return json
    }

    private fun norm(r: JSONObject, kindIn: String?): TmdbItem? {
        val kind = kindIn ?: r.str("media_type")
        if (kind != "movie" && kind != "tv") return null
        val ids = r.optJSONArray("genre_ids")
        val genres = if (ids == null) emptyList() else List(ids.length()) { ids.optInt(it) }.mapNotNull { GENRE_NAMES[it] }
        val date = r.str("release_date").ifEmpty { r.str("first_air_date") }
        return TmdbItem(
            id = r.optInt("id"),
            type = kind,
            title = r.str("title").ifEmpty { r.str("name") },
            original = r.str("original_title").ifEmpty { r.str("original_name") },
            year = date.take(4),
            overview = r.str("overview"),
            poster = img(r.str("poster_path"), "w342"),
            backdrop = img(r.str("backdrop_path"), "w780"),
            rating = r.optDouble("vote_average", 0.0).let { if (it.isNaN()) 0.0 else it },
            votes = r.optInt("vote_count"),
            genres = genres,
        )
    }

    /** Vrátí (položky, počet stránek). */
    fun page(path: String, params: Map<String, String>, page: Int, kind: String?): Pair<List<TmdbItem>, Int> {
        val d = get(path, params + ("page" to page.toString()))
        val arr = d.optJSONArray("results")
        val items = if (arr == null) emptyList() else List(arr.length()) { arr.optJSONObject(it) }
            .mapNotNull { if (it == null) null else norm(it, kind) }
        return items to d.optInt("total_pages", 1).coerceIn(1, 500)
    }

    fun chart(kind: String, chart: String, genre: Int, page: Int): Pair<List<TmdbItem>, Int> {
        val m = kind == "movie"
        val today = LocalDate.now().toString()
        val (path, p) = when (chart) {
            "popular" -> "$kind/popular" to emptyMap()
            "trending" -> "trending/$kind/week" to emptyMap()
            "top" -> "$kind/top_rated" to emptyMap()
            "news" -> "discover/$kind" to if (m) mapOf(
                "sort_by" to "primary_release_date.desc", "vote_count.gte" to "5",
                "release_date.lte" to today, "with_release_type" to "4|5|6",
            ) else mapOf("sort_by" to "first_air_date.desc", "vote_count.gte" to "5", "first_air_date.lte" to today)
            "tips" -> "discover/$kind" to mapOf(
                "sort_by" to "popularity.desc", "vote_average.gte" to "7", "vote_count.gte" to if (m) "500" else "200",
            )
            "kids" -> "discover/$kind" to mapOf(
                "sort_by" to "popularity.desc", "with_genres" to if (m) "16|10751" else "16|10762",
            )
            "genre" -> "discover/$kind" to mapOf(
                "sort_by" to "popularity.desc", "with_genres" to genre.toString(), "vote_count.gte" to "20",
            )
            "xmas" -> "discover/$kind" to mapOf(
                "sort_by" to "popularity.desc", "with_keywords" to XMAS_KW, "vote_count.gte" to if (m) "30" else "5",
            )
            "pohadky" -> "discover/movie" to mapOf(
                "sort_by" to "vote_count.desc", "with_original_language" to "cs", "with_genres" to "10751,14",
            )
            "xmas_cz" -> "discover/movie" to mapOf(
                "sort_by" to "vote_count.desc", "with_original_language" to "cs", "with_keywords" to XMAS_KW,
            )
            else -> "$kind/popular" to emptyMap()
        }
        val realKind = if (chart == "pohadky" || chart == "xmas_cz") "movie" else kind
        return page(path, p, page, realKind)
    }
}

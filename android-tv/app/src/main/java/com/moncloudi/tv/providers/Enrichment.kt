package com.moncloudi.tv.providers

import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.tvMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

data class TvPerson(
    val name: String,
    val role: String? = null,
    val photo: String? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
)

data class TvCredit(
    val title: String,
    val year: Int? = null,
    val posterUrl: String? = null,
    val isSeries: Boolean = false,
    val rating: Double? = null,
    val role: String? = null,
    val imdbId: String? = null,
)

data class TvPersonDetails(
    val name: String,
    val photo: String? = null,
    val bio: String? = null,
    val birthday: String? = null,
    val placeOfBirth: String? = null,
    val credits: List<TvCredit> = emptyList(),
)

/**
 * Zero-config cast face photos + clickable actor filmography (same proven pipeline as MonCloudi Desktop):
 * - Uses TMDB automatically if user entered an API key.
 * - Otherwise works out of the box via Cinemeta + Wikidata SPARQL + IMDb Suggestion portraits + Wikipedia FR + Metahub posters!
 */
object TvEnrichment {
    private val castCache = ConcurrentHashMap<String, List<TvPerson>>()
    private val personCache = ConcurrentHashMap<String, TvPersonDetails>()
    private val headshotCache = ConcurrentHashMap<String, Pair<String?, String?>>() // name -> (imdbId, photo)
    private val headers = mapOf("User-Agent" to "MonCloudiTV/3.6 (https://github.com/Nikola17/MonCloudi)")

    fun clear() {
        castCache.clear()
        personCache.clear()
    }

    private fun cleanTitle(raw: String): String =
        raw.replace(Regex("\\s*[(\\[](VF|VOSTFR|VO|FR|HD|4K|\\d{4})[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").trim()

    suspend fun castFor(response: LoadResponse): List<TvPerson> {
        val key = "${response.apiName}|${response.url}"
        castCache[key]?.let { return it }
        val result = withContext(Dispatchers.IO) {
            val tmdbKey = TvStore.settings.tmdbApiKey.trim()
            if (tmdbKey.isNotEmpty()) {
                fetchTmdbCast(response, tmdbKey)?.takeIf { it.isNotEmpty() }?.let { return@withContext it }
            }
            fetchZeroConfigCast(response)
        }
        castCache[key] = result
        return result
    }

    private suspend fun fetchTmdbCast(response: LoadResponse, apiKey: String): List<TvPerson>? = runCatching {
        val type = if (response.type == TvType.TvSeries || response.type == TvType.Anime) "tv" else "movie"
        val q = URLEncoder.encode(cleanTitle(response.name), "UTF-8")
        val search = tvMapper.readTree(app.get("https://api.themoviedb.org/3/search/$type?api_key=$apiKey&language=fr-FR&query=$q", timeout = 12).text)
        val first = search.path("results").firstOrNull() ?: return null
        val tmdbId = first.path("id").asInt(0).takeIf { it > 0 } ?: return null
        val credits = tvMapper.readTree(app.get("https://api.themoviedb.org/3/$type/$tmdbId/credits?api_key=$apiKey&language=fr-FR", timeout = 12).text)
        credits.path("cast").take(14).mapNotNull { c ->
            val name = c.path("name").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val profile = c.path("profile_path").asText().takeIf { it.startsWith("/") }
            TvPerson(
                name = name,
                role = c.path("character").asText().takeIf { it.isNotBlank() },
                photo = profile?.let { "https://image.tmdb.org/t/p/w342$it" },
                tmdbId = c.path("id").asInt(0).takeIf { it > 0 },
            )
        }
    }.getOrNull()

    private suspend fun fetchZeroConfigCast(response: LoadResponse): List<TvPerson> = coroutineScope {
        val existingActors = response.actors?.mapNotNull { it.actor.name.takeIf { n -> n.isNotBlank() } }.orEmpty()
        val cinemetaType = if (response.type == TvType.TvSeries || response.type == TvType.Anime) "series" else "movie"
        val q = URLEncoder.encode(cleanTitle(response.name), "UTF-8").replace("+", "%20")
        val meta = runCatching {
            val cat = tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/catalog/$cinemetaType/top/search=$q.json", timeout = 12).text)
            val imdb = cat.path("metas").firstOrNull()?.path("id")?.asText()?.takeIf { it.startsWith("tt") } ?: return@runCatching null
            tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/meta/$cinemetaType/$imdb.json", timeout = 12).text).path("meta")
        }.getOrNull()

        val imdbId = meta?.path("id")?.asText()?.takeIf { it.startsWith("tt") }
        val cinemetaCast = meta?.path("cast")?.mapNotNull { it.asText().takeIf { n -> n.isNotBlank() } }.orEmpty()
        val wikiCast = if (imdbId != null) fetchWikidataCast(imdbId) else emptyList()

        val merged = linkedMapOf<String, TvPerson>()
        for (p in wikiCast) merged.putIfAbsent(p.name.lowercase(), p)
        for (name in (cinemetaCast + existingActors)) {
            merged.putIfAbsent(name.lowercase(), TvPerson(name = name))
        }

        merged.values.take(14).map { person ->
            async {
                if (person.photo != null && person.imdbId != null) return@async person
                val (nm, photo) = imdbHeadshot(person.name)
                person.copy(
                    imdbId = person.imdbId ?: nm,
                    photo = person.photo ?: photo,
                )
            }
        }.awaitAll()
    }

    private suspend fun fetchWikidataCast(imdbId: String): List<TvPerson> = runCatching {
        val sparql = """
            SELECT DISTINCT ?actorLabel ?imdb WHERE {
              ?work wdt:P345 "$imdbId" .
              ?work wdt:P161 ?actor .
              OPTIONAL { ?actor wdt:P345 ?imdb . }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "fr,en". }
            } LIMIT 14
        """.trimIndent()
        val url = "https://query.wikidata.org/sparql?format=json&query=" + URLEncoder.encode(sparql, "UTF-8")
        val root = tvMapper.readTree(app.get(url, headers = headers + ("Accept" to "application/sparql-results+json"), timeout = 12).text)
        root.path("results").path("bindings").mapNotNull { b ->
            val label = b.path("actorLabel").path("value").asText().takeIf { it.isNotBlank() && !it.startsWith("Q") } ?: return@mapNotNull null
            val nm = b.path("imdb").path("value").asText().takeIf { it.startsWith("nm") }
            TvPerson(name = label, imdbId = nm)
        }
    }.getOrDefault(emptyList())

    private suspend fun imdbHeadshot(name: String): Pair<String?, String?> {
        val key = name.trim().lowercase()
        headshotCache[key]?.let { return it }
        val found = runCatching {
            val slug = URLEncoder.encode(key, "UTF-8").replace("+", "%20")
            val root = tvMapper.readTree(app.get("https://v3.sg.media-imdb.com/suggestion/x/$slug.json", headers = headers, timeout = 8).text)
            val match = root.path("d").firstOrNull { it.path("id").asText().startsWith("nm") }
            val nm = match?.path("id")?.asText()?.takeIf { it.startsWith("nm") }
            val rawUrl = match?.path("i")?.path("imageUrl")?.asText()?.takeIf { it.startsWith("http") }
            val photo = rawUrl?.replace(Regex("\\._V1_.*\\.jpg$", RegexOption.IGNORE_CASE), "._V1_UX320_.jpg")
            nm to photo
        }.getOrDefault(null to null)
        headshotCache[key] = found
        return found
    }

    suspend fun personDetails(person: TvPerson): TvPersonDetails {
        val key = "${person.tmdbId ?: ""}|${person.imdbId ?: ""}|${person.name.lowercase()}"
        personCache[key]?.let { return it }
        val details = withContext(Dispatchers.IO) {
            val tmdbKey = TvStore.settings.tmdbApiKey.trim()
            if (tmdbKey.isNotEmpty() && person.tmdbId != null) {
                fetchTmdbPerson(person.tmdbId, tmdbKey)?.let { return@withContext it }
            }
            fetchZeroConfigPerson(person)
        }
        personCache[key] = details
        return details
    }

    private suspend fun fetchTmdbPerson(tmdbId: Int, apiKey: String): TvPersonDetails? = runCatching {
        val root = tvMapper.readTree(
            app.get("https://api.themoviedb.org/3/person/$tmdbId?api_key=$apiKey&language=fr-FR&append_to_response=combined_credits", timeout = 12).text,
        )
        val photo = root.path("profile_path").asText().takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w342$it" }
        val credits = root.path("combined_credits").path("cast").mapNotNull { c ->
            val title = c.path("title").asText().ifBlank { c.path("name").asText() }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val date = c.path("release_date").asText().ifBlank { c.path("first_air_date").asText() }
            val poster = c.path("poster_path").asText().takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w342$it" }
            TvCredit(
                title = title,
                year = date.take(4).toIntOrNull(),
                posterUrl = poster,
                isSeries = c.path("media_type").asText() == "tv",
                rating = c.path("vote_average").asDouble(0.0).takeIf { it > 0.0 },
                role = c.path("character").asText().takeIf { it.isNotBlank() },
            )
        }.distinctBy { it.title.lowercase() to it.year }.sortedByDescending { it.year ?: 0 }
        TvPersonDetails(
            name = root.path("name").asText(),
            photo = photo,
            bio = root.path("biography").asText().takeIf { it.isNotBlank() },
            birthday = root.path("birthday").asText().takeIf { it.isNotBlank() },
            placeOfBirth = root.path("place_of_birth").asText().takeIf { it.isNotBlank() },
            credits = credits,
        )
    }.getOrNull()

    private suspend fun fetchZeroConfigPerson(person: TvPerson): TvPersonDetails = coroutineScope {
        val (resolvedNm, resolvedPhoto) = if (person.imdbId != null && person.photo != null) {
            person.imdbId to person.photo
        } else {
            imdbHeadshot(person.name)
        }
        val nm = person.imdbId ?: resolvedNm
        val wikiDeferred = async { fetchWikipediaSummary(person.name) }
        val creditsDeferred = async {
            if (nm != null) fetchWikidataFilmography(nm) else emptyList()
        }
        val (wikiBio, wikiThumb) = wikiDeferred.await()
        val credits = creditsDeferred.await()
        TvPersonDetails(
            name = person.name,
            photo = person.photo ?: resolvedPhoto ?: wikiThumb,
            bio = wikiBio,
            credits = credits,
        )
    }

    private suspend fun fetchWikipediaSummary(name: String): Pair<String?, String?> = runCatching {
        val slug = URLEncoder.encode(name.replace(' ', '_'), "UTF-8")
        val root = tvMapper.readTree(app.get("https://fr.wikipedia.org/api/rest_v1/page/summary/$slug", headers = headers, timeout = 10).text)
        val extract = root.path("extract").asText().takeIf { it.isNotBlank() }
        val thumb = root.path("thumbnail").path("source").asText().takeIf { it.startsWith("http") }
        extract to thumb
    }.getOrDefault(null to null)

    private suspend fun fetchWikidataFilmography(imdbPersonId: String): List<TvCredit> = runCatching {
        val sparql = """
            SELECT DISTINCT ?workLabel ?imdb ?year ?isSeries WHERE {
              ?actor wdt:P345 "$imdbPersonId" .
              ?work wdt:P161 ?actor .
              ?work wdt:P345 ?imdb .
              OPTIONAL { ?work wdt:P577 ?pubDate . BIND(YEAR(?pubDate) AS ?year) }
              BIND(EXISTS { ?work wdt:P31/wdt:P279* wd:Q5398426 } AS ?isSeries)
              SERVICE wikibase:label { bd:serviceParam wikibase:language "fr,en". }
            } ORDER BY DESC(?year) LIMIT 45
        """.trimIndent()
        val url = "https://query.wikidata.org/sparql?format=json&query=" + URLEncoder.encode(sparql, "UTF-8")
        val root = tvMapper.readTree(app.get(url, headers = headers + ("Accept" to "application/sparql-results+json"), timeout = 14).text)
        root.path("results").path("bindings").mapNotNull { b ->
            val title = b.path("workLabel").path("value").asText().takeIf { it.isNotBlank() && !it.startsWith("Q") } ?: return@mapNotNull null
            val tt = b.path("imdb").path("value").asText().takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            val year = b.path("year").path("value").asText().toIntOrNull()
            val isSeries = b.path("isSeries").path("value").asText() == "true"
            TvCredit(
                title = title,
                year = year,
                posterUrl = "https://images.metahub.space/poster/medium/$tt/img",
                isSeries = isSeries,
                imdbId = tt,
            )
        }.distinctBy { it.imdbId }
    }.getOrDefault(emptyList())
}

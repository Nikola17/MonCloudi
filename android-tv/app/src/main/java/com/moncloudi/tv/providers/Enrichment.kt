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

data class TvPerson(
    val name: String,
    val role: String? = null,
    val photo: String? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
)

data class TvSimilarTitle(
    val title: String,
    val posterUrl: String?,
    val year: Int?,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
)

data class TvEpisodeExtra(
    val title: String? = null,
    val overview: String? = null,
    val thumbnail: String? = null,
)

data class TvCollection(
    val id: Int,
    val name: String,
    val parts: List<TvSimilarTitle>,
)

/** Full PC-parity metadata enrichment (IMDb badge, directors, backdrop, logo, cast photos, similar titles, sagas, episode thumbnails). */
data class TvEnriched(
    val imdbId: String? = null,
    val imdbRating: String? = null,
    val directors: List<String> = emptyList(),
    val overview: String? = null,
    val background: String? = null,
    val logo: String? = null,
    val cast: List<TvPerson> = emptyList(),
    val similar: List<TvSimilarTitle> = emptyList(),
    val collection: TvCollection? = null,
    val episodes: Map<String, TvEpisodeExtra> = emptyMap(),
) {
    fun episode(season: Int?, episode: Int?) = if (episode == null) null else episodes["${season ?: 1}:$episode"]
}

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
 * Zero-config enrichment mirroring MonCloudi Desktop:
 * - IMDb rating, directors, logo, backdrop, episode thumbnails/descriptions, similar titles, cast face photos & clickable filmography!
 * - Uses TMDB automatically if an API key is provided; otherwise works 100% out of the box via Cinemeta + Wikidata + IMDb Suggestions + Wikipedia FR + Metahub.
 */
object TvEnrichment {
    /** LRU bornée et synchronisée : éviction des entrées les plus anciennes au-delà de [maxSize]. */
    private class LruCache<K, V>(private val maxSize: Int = 200) {
        private val map = object : LinkedHashMap<K, V>(maxSize, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > maxSize
        }
        @Synchronized fun get(key: K): V? = map[key]
        @Synchronized fun put(key: K, value: V) { map[key] = value }
        @Synchronized fun clear() { map.clear() }
    }

    private val enrichedCache = LruCache<String, TvEnriched>()
    private val personCache = LruCache<String, TvPersonDetails>()
    private val headshotCache = LruCache<String, Pair<String?, String?>>()
    private val genreCatalogCache = LruCache<String, List<TvSimilarTitle>>()
    private val headers = mapOf("User-Agent" to "MonCloudiTV/3.8 (https://github.com/Nikola17/MonCloudi)")

    fun clear() {
        enrichedCache.clear()
        personCache.clear()
        genreCatalogCache.clear()
    }

    internal fun cleanTitle(raw: String): String =
        raw.replace(Regex("\\s*[(\\[](VF|VOSTFR|VO|FR|HD|4K|\\d{4})[^)\\]]*[)\\]]", RegexOption.IGNORE_CASE), "").trim()

    suspend fun findImdbId(response: LoadResponse): String? = withContext(Dispatchers.IO) {
        Regex("tt\\d{5,}").find(response.url)?.value?.let { return@withContext it }
        runCatching {
            val cinemetaType = if (response.type == TvType.TvSeries || response.type == TvType.Anime || response.type == TvType.AsianDrama) "series" else "movie"
            val q = URLEncoder.encode(cleanTitle(response.name), "UTF-8").replace("+", "%20")
            val cat = tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/catalog/$cinemetaType/top/search=$q.json", timeout = 10).text)
            cat.path("metas").firstOrNull()?.path("id")?.asText()?.takeIf { it.startsWith("tt") }
        }.getOrNull()
    }

    suspend fun of(response: LoadResponse): TvEnriched? {
        if (response.type == TvType.Live) return null
        val key = "${response.apiName}|${response.url}"
        enrichedCache.get(key)?.let { return it }
        val result = withContext(Dispatchers.IO) {
            val tmdbKey = TvStore.settings.tmdbApiKey.trim()
            val base = fetchCinemetaEnriched(response) ?: TvEnriched()
            val withTmdb = if (tmdbKey.isNotEmpty()) fetchTmdbOverlay(response, base, tmdbKey) else base
            val finalCast = if (withTmdb.cast.none { it.photo != null }) {
                hydrateCastHeadshots(withTmdb.cast, response)
            } else withTmdb.cast
            val finalSimilar = if (withTmdb.similar.size < 6) {
                (withTmdb.similar + fetchGenreSimilar(response)).distinctBy { it.title.lowercase() }.take(16)
            } else withTmdb.similar
            withTmdb.copy(cast = finalCast, similar = finalSimilar)
        }
        enrichedCache.put(key, result)
        return result
    }

    suspend fun castFor(response: LoadResponse): List<TvPerson> = of(response)?.cast.orEmpty()

    suspend fun findDirectorAndImdb(title: String, type: TvType, itemUrl: String = ""): Pair<String?, String?> = withContext(Dispatchers.IO) {
        if (type == TvType.Live) return@withContext null to null
        val cinemetaType = if (type == TvType.TvSeries || type == TvType.Anime || type == TvType.AsianDrama) "series" else "movie"
        val imdb = Regex("tt\\d{5,}").find(itemUrl)?.value ?: runCatching {
            val q = URLEncoder.encode(cleanTitle(title), "UTF-8").replace("+", "%20")
            val cat = tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/catalog/$cinemetaType/top/search=$q.json", timeout = 8).text)
            cat.path("metas").firstOrNull()?.path("id")?.asText()?.takeIf { it.startsWith("tt") }
        }.getOrNull() ?: return@withContext null to null

        val tmdbMeta = fetchTmdbAddonMeta(cinemetaType, imdb)
        val tmdbDir = tmdbMeta?.first?.takeIf { it.isNotEmpty() }?.take(2)?.joinToString(", ")
        if (!tmdbDir.isNullOrBlank()) return@withContext tmdbDir to imdb

        val cinemetaDir = runCatching {
            val meta = tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/meta/$cinemetaType/$imdb.json", timeout = 8).text).path("meta")
            meta.path("director").mapNotNull { it.asText().takeIf { d -> d.isNotBlank() } }.take(2).joinToString(", ").ifBlank { null }
        }.getOrNull()
        cinemetaDir to imdb
    }

    internal fun parseTmdbAddonMeta(meta: com.fasterxml.jackson.databind.JsonNode): Pair<List<String>, List<TvPerson>> {
        val directors = buildList {
            meta.path("director").forEach { n ->
                val d = n.asText().trim()
                if (d.isNotEmpty() && d !in this) add(d)
            }
            meta.path("app_extras").path("directors").forEach { n ->
                val d = (if (n.isObject) n.path("name").asText() else n.asText()).trim()
                if (d.isNotEmpty() && d !in this) add(d)
            }
        }
        val cast = meta.path("app_extras").path("cast").take(15).mapNotNull { c ->
            val name = c.path("name").asText().trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val rawPhoto = c.path("photo").asText().trim()
            val photo = when {
                rawPhoto.startsWith("http") -> rawPhoto
                rawPhoto.startsWith("/") -> "https://image.tmdb.org/t/p/w342$rawPhoto"
                else -> null
            }
            val role = c.path("character").asText().trim().ifBlank { null }
            TvPerson(name = name, role = role, photo = photo)
        }
        return directors to cast
    }

    private suspend fun fetchTmdbAddonMeta(cinemetaType: String, imdbId: String): Pair<List<String>, List<TvPerson>>? = runCatching {
        val text = app.get("https://tmdb.elfhosted.com/meta/$cinemetaType/$imdbId.json", headers = headers, timeout = 8).text
        val meta = tvMapper.readTree(text).path("meta")
        if (meta.isMissingNode || meta.isNull) null else parseTmdbAddonMeta(meta)
    }.getOrNull()

    private suspend fun fetchCinemetaEnriched(response: LoadResponse): TvEnriched? = runCatching {
        val cinemetaType = if (response.type == TvType.TvSeries || response.type == TvType.Anime || response.type == TvType.AsianDrama) "series" else "movie"
        val imdb = Regex("tt\\d{5,}").find(response.url)?.value ?: run {
            val q = URLEncoder.encode(cleanTitle(response.name), "UTF-8").replace("+", "%20")
            val cat = tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/catalog/$cinemetaType/top/search=$q.json", timeout = 12).text)
            cat.path("metas").firstOrNull()?.path("id")?.asText()?.takeIf { it.startsWith("tt") }
        } ?: return null

        coroutineScope {
            val metaDef = async {
                runCatching { tvMapper.readTree(app.get("https://v3-cinemeta.strem.io/meta/$cinemetaType/$imdb.json", timeout = 12).text).path("meta") }.getOrNull()
            }
            val tmdbDef = async { fetchTmdbAddonMeta(cinemetaType, imdb) }
            val meta = metaDef.await() ?: return@coroutineScope null
            val tmdbExtra = tmdbDef.await()

            val episodes = mutableMapOf<String, TvEpisodeExtra>()
            meta.path("videos").forEach { v ->
                val s = v.path("season").asInt(1)
                val e = v.path("episode").asInt(v.path("number").asInt(0))
                if (e > 0) {
                    episodes["$s:$e"] = TvEpisodeExtra(
                        title = v.path("name").asText().ifBlank { null },
                        overview = v.path("overview").asText().ifBlank { v.path("description").asText() }.ifBlank { null },
                        thumbnail = v.path("thumbnail").asText().takeIf { it.startsWith("http") },
                    )
                }
            }
            val tmdbCast = tmdbExtra?.second.orEmpty()
            val castNames = meta.path("cast").mapNotNull { it.asText().takeIf { n -> n.isNotBlank() } }
            val mergedCast = linkedMapOf<String, TvPerson>()
            // Principal billed cast from TMDB addon first (15 top-billed stars with high-res portraits!)
            tmdbCast.forEach { mergedCast.putIfAbsent(it.name.lowercase(), it) }
            if (mergedCast.size < 6) {
                fetchWikidataCast(imdb).forEach { mergedCast.putIfAbsent(it.name.lowercase(), it) }
            }
            castNames.forEach { mergedCast.putIfAbsent(it.lowercase(), TvPerson(name = it)) }

            val cinemetaDirs = meta.path("director").mapNotNull { it.asText().takeIf { d -> d.isNotBlank() } }
            val directors = (tmdbExtra?.first.orEmpty() + cinemetaDirs).distinct()

            TvEnriched(
                imdbId = imdb,
                imdbRating = meta.path("imdbRating").asText().takeIf { it.isNotBlank() && it != "0" },
                directors = directors,
                overview = meta.path("description").asText().takeIf { it.isNotBlank() },
                background = meta.path("background").asText().takeIf { it.startsWith("http") },
                logo = meta.path("logo").asText().takeIf { it.startsWith("http") },
                cast = mergedCast.values.take(15).toList(),
                episodes = episodes,
            )
        }
    }.getOrNull()

    private suspend fun fetchTmdbOverlay(response: LoadResponse, base: TvEnriched, apiKey: String): TvEnriched = runCatching {
        val type = if (response.type == TvType.TvSeries || response.type == TvType.Anime) "tv" else "movie"
        val q = URLEncoder.encode(cleanTitle(response.name), "UTF-8")
        val search = tvMapper.readTree(app.get("https://api.themoviedb.org/3/search/$type?api_key=$apiKey&language=fr-FR&query=$q", timeout = 12).text)
        val first = search.path("results").firstOrNull() ?: return base
        val tmdbId = first.path("id").asInt(0).takeIf { it > 0 } ?: return base
        val details = tvMapper.readTree(
            app.get("https://api.themoviedb.org/3/$type/$tmdbId?api_key=$apiKey&language=fr-FR&append_to_response=credits,recommendations", timeout = 12).text,
        )
        val cast = details.path("credits").path("cast").take(14).mapNotNull { c ->
            val name = c.path("name").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val profile = c.path("profile_path").asText().takeIf { it.startsWith("/") }
            TvPerson(
                name = name,
                role = c.path("character").asText().takeIf { it.isNotBlank() },
                photo = profile?.let { "https://image.tmdb.org/t/p/w342$it" },
                tmdbId = c.path("id").asInt(0).takeIf { it > 0 },
            )
        }
        val similar = details.path("recommendations").path("results").take(16).mapNotNull { r ->
            val title = r.path("title").asText().ifBlank { r.path("name").asText() }.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val poster = r.path("poster_path").asText().takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w342$it" }
            val date = r.path("release_date").asText().ifBlank { r.path("first_air_date").asText() }
            TvSimilarTitle(
                title = title,
                posterUrl = poster,
                year = date.take(4).toIntOrNull(),
                rating = r.path("vote_average").asDouble(0.0).takeIf { it > 0.0 },
            )
        }
        val bg = details.path("backdrop_path").asText().takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w1280$it" }
        val directors = details.path("credits").path("crew").filter { it.path("job").asText() == "Director" }
            .mapNotNull { it.path("name").asText().takeIf { n -> n.isNotBlank() } }
        val collection = if (type == "movie") {
            details.path("belongs_to_collection").takeIf { it.isObject }?.let { col ->
                val colId = col.path("id").asInt(0)
                if (colId > 0) runCatching {
                    val full = tvMapper.readTree(app.get("https://api.themoviedb.org/3/collection/$colId?api_key=$apiKey&language=fr-FR", timeout = 10).text)
                    val parts = full.path("parts").mapNotNull { p ->
                        val t = p.path("title").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        TvSimilarTitle(
                            title = t,
                            posterUrl = p.path("poster_path").asText().takeIf { it.startsWith("/") }?.let { "https://image.tmdb.org/t/p/w342$it" },
                            year = p.path("release_date").asText().take(4).toIntOrNull(),
                            rating = p.path("vote_average").asDouble(0.0).takeIf { it > 0.0 },
                        )
                    }.sortedBy { it.year ?: Int.MAX_VALUE }
                    if (parts.size > 1) TvCollection(colId, full.path("name").asText().ifBlank { col.path("name").asText() }, parts) else null
                }.getOrNull() else null
            }
        } else null
        base.copy(
            overview = details.path("overview").asText().takeIf { it.isNotBlank() } ?: base.overview,
            background = bg ?: base.background,
            directors = directors.ifEmpty { base.directors },
            cast = cast.ifEmpty { base.cast },
            similar = similar.ifEmpty { base.similar },
            collection = collection ?: base.collection,
        )
    }.getOrDefault(base)

    private suspend fun hydrateCastHeadshots(initial: List<TvPerson>, response: LoadResponse): List<TvPerson> = coroutineScope {
        val list = if (initial.isNotEmpty()) initial else {
            response.actors?.mapNotNull { it.actor.name.takeIf { n -> n.isNotBlank() } }?.map { TvPerson(it) }.orEmpty()
        }
        list.take(14).map { person ->
            async {
                if (person.photo != null && person.imdbId != null) return@async person
                val (nm, photo) = imdbHeadshot(person.name)
                person.copy(imdbId = person.imdbId ?: nm, photo = person.photo ?: photo)
            }
        }.awaitAll()
    }

    private suspend fun fetchGenreSimilar(response: LoadResponse): List<TvSimilarTitle> = runCatching {
        val type = if (response.type == TvType.TvSeries || response.type == TvType.Anime) "series" else "movie"
        val genre = response.tags?.firstOrNull()?.trim()?.takeIf { it.isNotBlank() }
        val key = "$type|${genre ?: "top"}"
        val pool = genreCatalogCache.get(key) ?: run {
            val url = if (genre != null) {
                "https://v3-cinemeta.strem.io/catalog/$type/top/genre=${URLEncoder.encode(genre, "UTF-8")}.json"
            } else {
                "https://v3-cinemeta.strem.io/catalog/$type/top.json"
            }
            val root = tvMapper.readTree(app.get(url, timeout = 12).text)
            val fresh = root.path("metas").take(30).mapNotNull { m ->
                val title = m.path("name").asText().takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val poster = m.path("poster").asText().takeIf { it.startsWith("http") }
                TvSimilarTitle(
                    title = title,
                    posterUrl = poster,
                    year = m.path("releaseInfo").asText().take(4).toIntOrNull(),
                    rating = m.path("imdbRating").asText().toDoubleOrNull(),
                    genres = m.path("genres").map { it.asText() },
                )
            }
            genreCatalogCache.put(key, fresh)
            fresh
        }
        val selfClean = cleanTitle(response.name).lowercase()
        pool.filterNot { it.title.lowercase() == selfClean }.take(14)
    }.getOrDefault(emptyList())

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
        headshotCache.get(key)?.let { return it }
        val found = runCatching {
            val slug = URLEncoder.encode(key, "UTF-8").replace("+", "%20")
            val root = tvMapper.readTree(app.get("https://v3.sg.media-imdb.com/suggestion/x/$slug.json", headers = headers, timeout = 8).text)
            val match = root.path("d").firstOrNull { it.path("id").asText().startsWith("nm") }
            val nm = match?.path("id")?.asText()?.takeIf { it.startsWith("nm") }
            val rawUrl = match?.path("i")?.path("imageUrl")?.asText()?.takeIf { it.startsWith("http") }
            val photo = rawUrl?.replace(Regex("\\._V1_.*\\.jpg$", RegexOption.IGNORE_CASE), "._V1_UX320_.jpg")
            nm to photo
        }.getOrDefault(null to null)
        headshotCache.put(key, found)
        return found
    }

    suspend fun personDetails(person: TvPerson): TvPersonDetails {
        val key = "${person.tmdbId ?: ""}|${person.imdbId ?: ""}|${person.name.lowercase()}"
        personCache.get(key)?.let { return it }
        val details = withContext(Dispatchers.IO) {
            val tmdbKey = TvStore.settings.tmdbApiKey.trim()
            if (tmdbKey.isNotEmpty() && person.tmdbId != null) {
                fetchTmdbPerson(person.tmdbId, tmdbKey)?.let { return@withContext it }
            }
            fetchZeroConfigPerson(person)
        }
        personCache.put(key, details)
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
        val creditsDeferred = async { if (nm != null) fetchWikidataFilmography(nm) else emptyList() }
        val (wikiBio, wikiThumb) = wikiDeferred.await()
        TvPersonDetails(
            name = person.name,
            photo = person.photo ?: resolvedPhoto ?: wikiThumb,
            bio = wikiBio,
            credits = creditsDeferred.await(),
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

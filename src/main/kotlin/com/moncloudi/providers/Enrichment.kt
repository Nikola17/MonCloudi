package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.Recommender
import com.moncloudi.core.Store
import com.moncloudi.core.mapper
import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.ln

data class Person(
    val name: String,
    val role: String? = null,
    val photo: String? = null,
    val tmdbId: Int? = null,
    val imdbId: String? = null,
)

data class SimilarTitle(
    val title: String,
    val posterUrl: String?,
    val year: Int?,
    val rating: Double? = null,
    val genres: List<String> = emptyList(),
)

data class EpisodeExtra(val title: String?, val overview: String?, val thumbnail: String?)

/** A TMDB collection (movie saga): its name and parts, in chronological order. */
data class TmdbCollection(
    val id: Int,
    val name: String,
    val parts: List<SimilarTitle>,
)

/** What a details page can add to what the extension gives. */
data class Enriched(
    val imdbRating: String? = null,
    val directors: List<String> = emptyList(),
    val awards: String? = null,
    val overview: String? = null,
    val background: String? = null,
    val logo: String? = null,
    val cast: List<Person> = emptyList(),
    val similar: List<SimilarTitle> = emptyList(),
    /** By "season:episode". */
    val episodes: Map<String, EpisodeExtra> = emptyMap(),
    /** Age rating from TMDB (France first, then the United States). */
    val certification: String? = null,
    /** The movie saga this title belongs to (TMDB collection, needs the TMDB key). */
    val collection: TmdbCollection? = null,
) {
    fun episode(season: Int?, episode: Int?) = if (episode == null) null else episodes["${season ?: 1}:$episode"]
}

/**
 * Richer details pages: Cinemeta (no account) gives the IMDb rating, director, logo, background,
 * episode pictures AND content-similar recommendations (scored by shared genres, director, cast,
 * era and rating — plus Jikan recommendations for anime); with a free TMDB API key, localized French
 * TMDB recommendations, cast photos and French episode summaries are used too.
 */
object Enrichment {
    internal var tmdbBase = "https://api.themoviedb.org/3"
    private const val IMAGES = "https://image.tmdb.org/t/p"
    private val cache = mutableMapOf<String, Enriched>()
    /** Cached Cinemeta genre catalogs ("movie|Action" -> list of metas), so recommendations are fast. */
    private val genreCatalogCache = ConcurrentHashMap<String, List<JsonNode>>()
    /** Cached actor face portraits & IMDb nm-ids ("normalized name" -> (imdbId, photoUrl)). */
    private val personIdentityCache = ConcurrentHashMap<String, Pair<String?, String?>>()
    /** Cached actor pages ("key" -> PersonDetails). */
    private val personDetailsCache = ConcurrentHashMap<String, PersonDetails>()

    suspend fun of(response: LoadResponse): Enriched? {
        val key = response.apiName + "|" + response.url
        synchronized(cache) { cache[key] }?.let { return it }
        val meta = runCatching { Cinemeta.meta(response) }.getOrNull()
        var enriched = meta?.let(::fromCinemeta) ?: Enriched()
        val tmdbKey = Store.settings.tmdbApiKey.trim()
        if (tmdbKey.isNotEmpty()) {
            enriched = runCatching { withTmdb(enriched, response, meta, tmdbKey) }
                .onFailure { Logger.info("TMDB : ${it.message}") }.getOrDefault(enriched)
        }
        // Populate cast face photos & IMDb actor IDs even without a TMDB API key!
        if (response.type != TvType.Live && (enriched.cast.isEmpty() || enriched.cast.none { it.photo != null })) {
            val zeroConfigCast = runCatching { enrichCastWithoutTmdb(response, meta, enriched.cast) }
                .onFailure { Logger.info("Distribution : ${it.message}") }
                .getOrDefault(enriched.cast)
            if (zeroConfigCast.isNotEmpty()) enriched = enriched.copy(cast = zeroConfigCast)
        }
        // Always ensure relevant similar recommendations exist even without a TMDB API key!
        if (enriched.similar.size < 6 && response.type != TvType.Live) {
            val fallback = runCatching { zeroConfigSimilar(response, meta) }
                .onFailure { Logger.info("Similaires : ${it.message}") }
                .getOrDefault(emptyList())
            if (fallback.isNotEmpty()) {
                val merged = (enriched.similar + fallback).distinctBy { Recommender.normalizedTitle(it.title) }.take(20)
                enriched = enriched.copy(similar = merged)
            }
        }
        // Nothing older than 1990 among the suggestions.
        enriched = enriched.copy(similar = enriched.similar.filter { Recommender.recentEnough(it.year) })
        if (meta == null && enriched == Enriched()) return null
        synchronized(cache) { cache[key] = enriched }
        return enriched
    }

    internal fun fromCinemeta(meta: JsonNode): Enriched = Enriched(
        imdbRating = meta.path("imdbRating").asText().takeIf { it.isNotBlank() && it != "0" },
        directors = meta.path("director").map { it.asText() }.filter { it.isNotBlank() },
        awards = meta.path("awards").asText().takeIf { it.isNotBlank() },
        overview = meta.path("description").asText().takeIf { it.isNotBlank() },
        background = meta.path("background").asText().takeIf { it.startsWith("http") },
        logo = meta.path("logo").asText().takeIf { it.startsWith("http") },
        cast = meta.path("cast").map { Person(it.asText()) },
        episodes = meta.path("videos").filter { it.has("episode") || it.has("number") }.associate { video ->
            "${video.path("season").asInt(1)}:${video.path("episode").asInt(video.path("number").asInt())}" to EpisodeExtra(
                video.path("name").asText().ifBlank { null },
                video.path("overview").asText().ifBlank { video.path("description").asText() }.ifBlank { null },
                video.path("thumbnail").asText().takeIf { it.startsWith("http") },
            )
        },
    )

    /**
     * Relevant similar titles without requiring any API key:
     * - Anime with MAL id: official Jikan community recommendations.
     * - Movies & series: multi-genre Cinemeta catalog lookup scored by shared genres (Jaccard + count),
     *   same director, shared cast, era proximity, and IMDb rating.
     */
    private suspend fun zeroConfigSimilar(response: LoadResponse, meta: JsonNode?): List<SimilarTitle> = coroutineScope {
        val isAnime = response.type in setOf(TvType.Anime, TvType.AnimeMovie, TvType.OVA)
        if (isAnime) {
            val malId = response.syncData["MAL"]?.toIntOrNull()
            if (malId != null) {
                val jikan = runCatching { fetchJikanRecommendations(malId) }.getOrDefault(emptyList())
                if (jikan.size >= 6) return@coroutineScope jikan
            }
        }
        val type = Cinemeta.typeOf(response)
        val targetId = meta?.path("id")?.asText()?.takeIf { it.isNotBlank() }
        val targetTitle = Recommender.normalizedTitle(response.name)
        val targetGenres = (meta?.path("genres")?.map { it.asText() }.orEmpty().ifEmpty {
            meta?.path("genre")?.map { it.asText() }.orEmpty()
        } + response.tags.orEmpty().mapNotNull(::mapFrenchGenreToCinemeta)).map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (targetGenres.isEmpty()) return@coroutineScope emptyList()

        val targetDirectors = meta?.path("director")?.map { it.asText().lowercase() }.orEmpty().toSet()
        val targetCast = (meta?.path("cast")?.map { it.asText().lowercase() }.orEmpty() +
            response.actors?.map { it.actor.name.lowercase() }.orEmpty()).toSet()
        val targetYear = response.year ?: meta?.path("releaseInfo")?.asText()?.take(4)?.toIntOrNull()

        val catalogs = targetGenres.take(3).map { genre ->
            async { fetchCinemetaGenreCatalog(type, genre) }
        }.awaitAll().flatten()

        rankSimilarNodes(
            candidates = catalogs,
            targetId = targetId,
            targetNormalizedTitle = targetTitle,
            targetGenres = targetGenres.map { it.lowercase() }.toSet(),
            targetDirectors = targetDirectors,
            targetCast = targetCast,
            targetYear = targetYear,
        )
    }

    private suspend fun fetchJikanRecommendations(malId: Int): List<SimilarTitle> {
        val root = mapper.readTree(app.get("https://api.jikan.moe/v4/anime/$malId/recommendations", timeout = 12).text)
        return root.path("data").take(20).mapNotNull { rec ->
            val entry = rec.path("entry")
            val title = entry.path("title").asText().ifBlank { return@mapNotNull null }
            val poster = entry.path("images").path("jpg").path("large_image_url").asText()
                .ifBlank { entry.path("images").path("jpg").path("image_url").asText() }
                .takeIf { it.startsWith("http") }
            SimilarTitle(title, poster, null, null, listOf("Anime"))
        }
    }

    private suspend fun fetchCinemetaGenreCatalog(type: String, genre: String): List<JsonNode> {
        val cacheKey = "$type|${genre.lowercase()}"
        genreCatalogCache[cacheKey]?.let { return it }
        val encoded = URLEncoder.encode(genre, Charsets.UTF_8).replace("+", "%20")
        val metas = runCatching {
            mapper.readTree(app.get("${Cinemeta.base}/catalog/$type/top/genre=$encoded.json", timeout = 12).text)
                .path("metas").toList()
        }.getOrDefault(emptyList())
        if (metas.isNotEmpty()) genreCatalogCache[cacheKey] = metas
        return metas
    }

    internal fun rankSimilarNodes(
        candidates: List<JsonNode>,
        targetId: String?,
        targetNormalizedTitle: String,
        targetGenres: Set<String>,
        targetDirectors: Set<String>,
        targetCast: Set<String>,
        targetYear: Int?,
        limit: Int = 18,
    ): List<SimilarTitle> {
        val seen = HashSet<String>()
        return candidates.mapNotNull { node ->
            val id = node.path("id").asText()
            val title = node.path("name").asText().ifBlank { return@mapNotNull null }
            val norm = Recommender.normalizedTitle(title)
            if (id.isNotBlank() && id == targetId) return@mapNotNull null
            if (norm == targetNormalizedTitle || norm.isEmpty()) return@mapNotNull null
            if (!seen.add(id.ifBlank { norm }) || !seen.add("t:$norm")) return@mapNotNull null

            val genres = node.path("genres").map { it.asText() }.filter { it.isNotBlank() }
                .ifEmpty { node.path("genre").map { it.asText() }.filter { it.isNotBlank() } }
            val genreSet = genres.map { it.lowercase() }.toSet()
            val sharedGenres = genreSet.intersect(targetGenres).size
            val unionGenres = genreSet.union(targetGenres).size.coerceAtLeast(1)
            val jaccard = sharedGenres.toDouble() / unionGenres

            val directors = node.path("director").map { it.asText().lowercase() }.toSet()
            val sharedDirectors = directors.intersect(targetDirectors).size
            val cast = node.path("cast").map { it.asText().lowercase() }.toSet()
            val sharedCast = cast.intersect(targetCast).size

            val year = node.path("releaseInfo").asText().take(4).toIntOrNull()
            val eraBonus = when {
                targetYear == null || year == null -> 0.0
                abs(targetYear - year) <= 6 -> 1.2
                abs(targetYear - year) <= 12 -> 0.6
                else -> 0.0
            }
            val rating = node.path("imdbRating").asText().toDoubleOrNull()?.takeIf { it > 0.0 }
            val ratingBonus = (rating ?: 6.2) * 0.35
            val pop = node.path("popularities").path("moviedb").asDouble(node.path("popularity").asDouble(0.0))
            val popBonus = ln(1.0 + pop.coerceAtLeast(0.0)) * 0.18

            val score = (sharedGenres * 3.5) + (jaccard * 4.5) + (sharedDirectors * 5.0) +
                (sharedCast * 2.0) + eraBonus + ratingBonus + popBonus

            val poster = node.path("poster").asText().takeIf { it.startsWith("http") }
                ?.replace("/poster/small/", "/poster/medium/")
            score to SimilarTitle(title, poster, year, rating, genres.take(2))
        }.sortedByDescending { it.first }.take(limit).map { it.second }
    }

    private fun mapFrenchGenreToCinemeta(tag: String): String? = when (tag.trim().lowercase()) {
        "action" -> "Action"
        "aventure", "adventure" -> "Adventure"
        "animation", "animé", "anime" -> "Animation"
        "biographie", "biopic", "biography" -> "Biography"
        "comédie", "comedie", "comedy" -> "Comedy"
        "crime", "policier" -> "Crime"
        "documentaire", "documentary" -> "Documentary"
        "drame", "drama" -> "Drama"
        "famille", "familial", "family" -> "Family"
        "fantastique", "fantasy" -> "Fantasy"
        "histoire", "historique", "history" -> "History"
        "horreur", "épouvante", "epouvante", "horror" -> "Horror"
        "musique", "musical", "music" -> "Music"
        "mystère", "mystere", "mystery" -> "Mystery"
        "romance", "romantique" -> "Romance"
        "science-fiction", "sci-fi", "sf" -> "Sci-Fi"
        "sport", "sports" -> "Sport"
        "thriller", "suspense" -> "Thriller"
        "guerre", "war" -> "War"
        "western" -> "Western"
        else -> null
    }

    private suspend fun tmdb(path: String, key: String): JsonNode {
        val separator = if ('?' in path) '&' else '?'
        return mapper.readTree(app.get("$tmdbBase/$path${separator}api_key=$key&language=fr-FR", timeout = 15).text)
    }

    /** One TMDB result node (search, recommendation, collection part) as a [SimilarTitle]. */
    private fun parseTmdbItem(it: JsonNode): SimilarTitle? {
        val title = it.path("title").asText().ifBlank { it.path("name").asText() }.ifBlank { return null }
        val voteAvg = it.path("vote_average").asDouble(0.0).takeIf { v -> v > 0.0 }
        return SimilarTitle(
            title = title,
            posterUrl = it.path("poster_path").asText().takeIf { p -> p.startsWith("/") }?.let { p -> "$IMAGES/w342$p" },
            year = (it.path("release_date").asText().ifBlank { it.path("first_air_date").asText() }).take(4).toIntOrNull(),
            rating = voteAvg,
        )
    }

    /**
     * The movie saga of a TMDB movie details node (`belongs_to_collection`): every part of the
     * collection, in chronological order. Null when the movie has no collection or the fetch fails.
     */
    internal suspend fun collectionOf(details: JsonNode, key: String): TmdbCollection? {
        val col = details.path("belongs_to_collection").takeIf { it.isObject } ?: return null
        val colId = col.path("id").asInt(0)
        if (colId <= 0) return null
        return runCatching {
            val full = tmdb("collection/$colId", key)
            TmdbCollection(
                id = colId,
                name = full.path("name").asText().ifBlank { col.path("name").asText() },
                parts = full.path("parts").mapNotNull(::parseTmdbItem).sortedBy { it.year ?: Int.MAX_VALUE },
            )
        }.getOrNull()
    }

    private suspend fun withTmdb(base: Enriched, response: LoadResponse, meta: JsonNode?, key: String): Enriched = coroutineScope {
        val type = if (Cinemeta.typeOf(response) == "movie") "movie" else "tv"
        val id = meta?.path("moviedb_id")?.asInt(0)?.takeIf { it > 0 } ?: run {
            val query = URLEncoder.encode(Cinemeta.cleanTitle(response.name), Charsets.UTF_8)
            val yearParam = response.year?.let { if (type == "movie") "&year=$it" else "&first_air_date_year=$it" }.orEmpty()
            tmdb("search/$type?query=$query$yearParam", key).path("results").firstOrNull()?.path("id")?.asInt(0)?.takeIf { it > 0 }
        } ?: return@coroutineScope base
        val details = tmdb("$type/$id?append_to_response=credits,recommendations,similar,${if (type == "movie") "release_dates,belongs_to_collection" else "content_ratings"}", key)
        val certification = certificationOf(details, type)
        val cast = details.path("credits").path("cast").take(20).map {
            Person(
                it.path("name").asText(),
                it.path("character").asText().ifBlank { null },
                it.path("profile_path").asText().takeIf { p -> p.startsWith("/") }?.let { p -> "$IMAGES/w185$p" },
                it.path("id").asInt(0).takeIf { id -> id > 0 },
            )
        }
        fun parseTmdbList(node: JsonNode) = node.path("results").mapNotNull(::parseTmdbItem)
        // Blend TMDB recommendations (collaborative) first, then similar (content-based), deduplicated.
        val similar = (parseTmdbList(details.path("recommendations")) + parseTmdbList(details.path("similar")))
            .distinctBy { Recommender.normalizedTitle(it.title) }
            .take(20)
        // The movie saga (TMDB collection): every part, in chronological order.
        val collection = if (type == "movie") collectionOf(details, key) else null
        // French episode titles, summaries and pictures, season by season.
        val seasons = if (type == "tv") {
            details.path("seasons").map { it.path("season_number").asInt() }.filter { it > 0 }.take(30).map { number ->
                async {
                    runCatching { tmdb("tv/$id/season/$number", key) }.getOrNull()?.path("episodes")?.associate { ep ->
                        "$number:${ep.path("episode_number").asInt()}" to EpisodeExtra(
                            ep.path("name").asText().ifBlank { null },
                            ep.path("overview").asText().ifBlank { null },
                            ep.path("still_path").asText().takeIf { p -> p.startsWith("/") }?.let { p -> "$IMAGES/w300$p" },
                        )
                    }.orEmpty()
                }
            }.awaitAll().fold(emptyMap<String, EpisodeExtra>()) { acc, map -> acc + map }
        } else {
            emptyMap()
        }
        base.copy(
            overview = details.path("overview").asText().ifBlank { null } ?: base.overview,
            cast = cast.ifEmpty { base.cast },
            similar = similar,
            // TMDB in French first, Cinemeta (English) for what it lacks.
            episodes = base.episodes + seasons.mapValues { (k, v) ->
                val fallback = base.episodes[k]
                EpisodeExtra(v.title ?: fallback?.title, v.overview ?: fallback?.overview, v.thumbnail ?: fallback?.thumbnail)
            },
            background = base.background ?: details.path("backdrop_path").asText().takeIf { it.startsWith("/") }?.let { "$IMAGES/w1280$it" },
            certification = certification ?: base.certification,
            collection = collection ?: base.collection,
        )
    }

    /** "release_dates" (films) or "content_ratings" (series) of TMDB: France, then the United States. */
    internal fun certificationOf(details: JsonNode, type: String): String? {
        val byCountry = if (type == "movie") {
            details.path("release_dates").path("results").associate { country ->
                country.path("iso_3166_1").asText() to country.path("release_dates").map { it.path("certification").asText() }.firstOrNull { it.isNotBlank() }
            }
        } else {
            details.path("content_ratings").path("results").associate { it.path("iso_3166_1").asText() to it.path("rating").asText().ifBlank { null } }
        }
        return listOf("FR", "US", "GB", "DE").firstNotNullOfOrNull { byCountry[it] }
    }

    /** What the actor page shows, from TMDB or zero-config Wikidata + IMDb + Wikipedia. */
    data class PersonDetails(
        val name: String,
        val photo: String? = null,
        val knownFor: String? = null,
        val birthday: String? = null,
        val place: String? = null,
        val deathday: String? = null,
        val bio: String? = null,
        /** Filmography, newest releases first. */
        val credits: List<SimilarTitle> = emptyList(),
    )

    private val wikidataHeaders = mapOf(
        "User-Agent" to "MonCloudi/3.5 (https://github.com/Nikola17/MonCloudi)",
        "Accept" to "application/sparql-results+json",
    )

    /** Expands cast & resolves real face portraits + IMDb nm-IDs with zero API key needed. */
    private suspend fun enrichCastWithoutTmdb(response: LoadResponse, meta: JsonNode?, baseCast: List<Person>): List<Person> = coroutineScope {
        val merged = linkedMapOf<String, Person>()
        fun addPerson(p: Person) {
            val clean = p.name.trim()
            if (clean.isEmpty()) return
            val k = Recommender.normalizedTitle(clean)
            if (k.isEmpty()) return
            val existing = merged[k]
            if (existing == null) {
                merged[k] = p.copy(name = clean)
            } else {
                merged[k] = existing.copy(
                    role = existing.role ?: p.role,
                    photo = existing.photo ?: p.photo,
                    tmdbId = existing.tmdbId ?: p.tmdbId,
                    imdbId = existing.imdbId ?: p.imdbId,
                )
            }
        }

        baseCast.forEach(::addPerson)
        response.actors.orEmpty().forEach { actorData ->
            addPerson(
                Person(
                    name = actorData.actor.name,
                    role = actorData.roleString?.ifBlank { null },
                    photo = actorData.actor.image?.takeIf { it.startsWith("http") },
                ),
            )
        }

        // Expand cast up to 14 actors via Wikidata using the IMDb title id (gives full cast + nm-ids + Wikimedia fallback).
        val titleImdb = meta?.path("id")?.asText()?.takeIf { Regex("tt\\d+").matches(it) }
        if (titleImdb != null) {
            runCatching { fetchWikidataCast(titleImdb) }.getOrDefault(emptyList()).forEach(::addPerson)
        }

        val candidates = merged.values.take(14)
        // Fetch crisp IMDb headshots + nm-IDs in parallel (cached in memory across screens).
        candidates.map { person ->
            async {
                if (person.photo != null && person.imdbId != null) return@async person
                val (nmId, imdbPhoto) = lookupPersonIdentity(person.name)
                person.copy(
                    photo = imdbPhoto ?: person.photo,
                    imdbId = person.imdbId ?: nmId,
                )
            }
        }.awaitAll()
    }

    private suspend fun fetchWikidataCast(titleImdbId: String): List<Person> {
        val sparql = """
            SELECT ?actorLabel ?nm (SAMPLE(?img) AS ?photo) WHERE {
              ?film wdt:P345 "$titleImdbId" .
              ?film wdt:P161 ?actor .
              OPTIONAL { ?actor wdt:P345 ?nm }
              OPTIONAL { ?actor wdt:P18 ?img }
              SERVICE wikibase:label { bd:serviceParam wikibase:language "fr,en" . }
            } GROUP BY ?actorLabel ?nm LIMIT 16
        """.trimIndent()
        val url = "https://query.wikidata.org/sparql?format=json&query=" + URLEncoder.encode(sparql, Charsets.UTF_8)
        val root = mapper.readTree(app.get(url, headers = wikidataHeaders, timeout = 12).text)
        return root.path("results").path("bindings").mapNotNull { row ->
            val name = row.path("actorLabel").path("value").asText().trim()
            if (name.isEmpty() || Regex("Q\\d+").matches(name)) return@mapNotNull null
            val nm = row.path("nm").path("value").asText().takeIf { it.startsWith("nm") }
            val wikiImg = row.path("photo").path("value").asText().takeIf { it.startsWith("http") }
                ?.let { wikimediaThumbUrl(it, 260) }
            Person(name = name, photo = wikiImg, imdbId = nm)
        }
    }

    internal fun wikimediaThumbUrl(rawUrl: String, width: Int = 300): String {
        val normalized = rawUrl.replace("http://", "https://")
        return if ("Special:FilePath" in normalized && "width=" !in normalized) {
            val sep = if ('?' in normalized) '&' else '?'
            "$normalized${sep}width=$width"
        } else normalized
    }

    internal fun resizeImdbPhoto(url: String, width: Int = 300): String =
        if ("._V1_." in url) url.replace("._V1_.", "._V1_UX${width}_.") else url

    /** Resolves an actor's IMDb `nmXXXXXXX` id and crisp portrait URL via IMDb's public suggestion endpoint (zero key). */
    internal suspend fun lookupPersonIdentity(name: String): Pair<String?, String?> {
        val key = Recommender.normalizedTitle(name)
        if (key.isEmpty()) return null to null
        personIdentityCache[key]?.let { return it }
        val found = runCatching {
            val encoded = URLEncoder.encode(name.trim(), Charsets.UTF_8).replace("+", "%20")
            val root = mapper.readTree(app.get("https://v3.sg.media-imdb.com/suggestion/x/$encoded.json", timeout = 8).text)
            val match = root.path("d").firstOrNull { node ->
                node.path("id").asText().startsWith("nm") &&
                    Recommender.normalizedTitle(node.path("l").asText()) == key
            } ?: root.path("d").firstOrNull { it.path("id").asText().startsWith("nm") }
            val nm = match?.path("id")?.asText()?.takeIf { it.startsWith("nm") }
            val img = match?.path("i")?.path("imageUrl")?.asText()?.takeIf { it.startsWith("http") }
                ?.let { resizeImdbPhoto(it, 320) }
            nm to img
        }.getOrDefault(null to null)
        personIdentityCache[key] = found
        return found
    }

    /** Loads an actor's profile & latest filmography — uses TMDB when a key is configured, otherwise zero-config IMDb + Wikipedia + Wikidata. */
    suspend fun personDetailsFor(
        name: String,
        tmdbId: Int? = null,
        imdbId: String? = null,
        fallbackPhoto: String? = null,
    ): PersonDetails? {
        val cacheKey = "${tmdbId ?: ""}|${imdbId ?: ""}|${Recommender.normalizedTitle(name)}"
        personDetailsCache[cacheKey]?.let { return it }

        val tmdbKey = Store.settings.tmdbApiKey.trim()
        val result = if (tmdbKey.isNotEmpty()) {
            val resolvedId = tmdbId ?: runCatching {
                val q = URLEncoder.encode(name, Charsets.UTF_8)
                tmdb("search/person?query=$q", tmdbKey).path("results").firstOrNull()?.path("id")?.asInt(0)?.takeIf { it > 0 }
            }.getOrNull()
            resolvedId?.let { personDetails(it, tmdbKey) }
        } else {
            null
        } ?: zeroConfigPersonDetails(name, imdbId, fallbackPhoto)

        if (result != null) personDetailsCache[cacheKey] = result
        return result
    }

    /** An actor's page from TMDB, sorted newest movies & series first. */
    suspend fun personDetails(id: Int, key: String): PersonDetails? = runCatching {
        val person = tmdb("person/$id", key)
        val credits = tmdb("person/$id/combined_credits", key)
        PersonDetails(
            name = person.path("name").asText(),
            photo = person.path("profile_path").asText().takeIf { it.startsWith("/") }?.let { "$IMAGES/h632$it" },
            knownFor = person.path("known_for_department").asText().ifBlank { null },
            birthday = person.path("birthday").asText().ifBlank { null },
            place = person.path("place_of_birth").asText().ifBlank { null },
            deathday = person.path("deathday").asText().ifBlank { null },
            bio = person.path("biography").asText().ifBlank { null },
            credits = credits.path("cast").asSequence()
                .mapNotNull { c ->
                    val title = c.path("title").asText().ifBlank { c.path("name").asText() }.ifBlank { return@mapNotNull null }
                    val year = (c.path("release_date").asText().ifBlank { c.path("first_air_date").asText() }).take(4).toIntOrNull()
                    val mediaType = when (c.path("media_type").asText()) {
                        "tv" -> "Série"
                        "movie" -> "Film"
                        else -> null
                    }
                    val pop = c.path("popularity").asDouble(0.0)
                    Triple(
                        year ?: 0,
                        pop,
                        SimilarTitle(
                            title = title,
                            posterUrl = c.path("poster_path").asText().takeIf { it.startsWith("/") }?.let { "$IMAGES/w342$it" },
                            year = year,
                            rating = c.path("vote_average").asDouble(0.0).takeIf { v -> v > 0.0 },
                            genres = listOfNotNull(mediaType, c.path("character").asText().ifBlank { null }),
                        ),
                    )
                }
                .sortedWith(compareByDescending<Triple<Int, Double, SimilarTitle>> { it.first }.thenByDescending { it.second })
                .map { it.third }
                .distinctBy { Recommender.normalizedTitle(it.title) }
                .take(45)
                .toList(),
        )
    }.getOrNull()

    /** Zero-config actor page (no TMDB key): IMDb portrait + French Wikipedia bio + Wikidata latest filmography + Metahub posters. */
    private suspend fun zeroConfigPersonDetails(name: String, knownImdbId: String?, fallbackPhoto: String?): PersonDetails? = coroutineScope {
        val identityJob = async { lookupPersonIdentity(name) }
        val wikiJob = async { fetchWikipediaSummary(name) }

        val (lookedUpNm, lookedUpPhoto) = identityJob.await()
        val nmId = knownImdbId ?: lookedUpNm
        val wiki = wikiJob.await()

        val rawCredits = if (nmId != null) {
            runCatching { fetchWikidataFilmography(nmId) }.getOrDefault(emptyList())
        } else {
            emptyList()
        }

        // Fill in any missing titles or ratings on the most recent titles via Cinemeta in parallel.
        val resolvedCredits = rawCredits.mapIndexed { idx, entry ->
            async {
                val needsMeta = entry.title.isBlank() || idx < 10
                val meta = if (needsMeta && entry.imdbId.startsWith("tt")) {
                    runCatching { Cinemeta.meta(if (entry.isTv) "series" else "movie", entry.imdbId) }.getOrNull()
                } else null
                val title = entry.title.ifBlank { meta?.path("name")?.asText().orEmpty() }.trim()
                if (title.isEmpty()) return@async null
                val year = entry.year ?: meta?.path("releaseInfo")?.asText()?.take(4)?.toIntOrNull()
                val rating = meta?.path("imdbRating")?.asText()?.toDoubleOrNull()?.takeIf { it > 0.0 }
                val poster = meta?.path("poster")?.asText()?.takeIf { it.startsWith("http") }
                    ?: "https://images.metahub.space/poster/medium/${entry.imdbId}/img"
                SimilarTitle(
                    title = title,
                    posterUrl = poster,
                    year = year,
                    rating = rating,
                    genres = listOf(if (entry.isTv) "Série" else "Film"),
                )
            }
        }.awaitAll().filterNotNull()
            .distinctBy { Recommender.normalizedTitle(it.title) }
            .sortedByDescending { it.year ?: 0 }

        val photo = fallbackPhoto ?: lookedUpPhoto ?: wiki?.photo
        if (photo == null && wiki?.bio == null && resolvedCredits.isEmpty()) return@coroutineScope null
        PersonDetails(
            name = wiki?.title ?: name,
            photo = photo,
            knownFor = wiki?.description?.replaceFirstChar { it.uppercase() },
            bio = wiki?.bio,
            credits = resolvedCredits,
        )
    }

    private data class WikiSummary(val title: String?, val description: String?, val bio: String?, val photo: String?)

    private suspend fun fetchWikipediaSummary(name: String): WikiSummary? {
        val slug = URLEncoder.encode(name.trim().replace(' ', '_'), Charsets.UTF_8)
        for (lang in listOf("fr", "en")) {
            val found = runCatching {
                val res = app.get(
                    "https://$lang.wikipedia.org/api/rest_v1/page/summary/$slug",
                    headers = mapOf("User-Agent" to "MonCloudi/3.5 (https://github.com/Nikola17/MonCloudi)"),
                    timeout = 8,
                )
                if (res.code !in 200..299) return@runCatching null
                val node = mapper.readTree(res.text)
                if (node.path("type").asText() == "disambiguation") return@runCatching null
                WikiSummary(
                    title = node.path("title").asText().ifBlank { null },
                    description = node.path("description").asText().ifBlank { null },
                    bio = node.path("extract").asText().ifBlank { null },
                    photo = node.path("thumbnail").path("source").asText().takeIf { it.startsWith("http") },
                )
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private data class WikidataCredit(val imdbId: String, val title: String, val year: Int?, val isTv: Boolean)

    private suspend fun fetchWikidataFilmography(nmId: String): List<WikidataCredit> {
        val sparql = """
            SELECT ?film ?imdb (MIN(YEAR(?date)) AS ?year) (SAMPLE(?label) AS ?title) (SAMPLE(?isTv) AS ?tv) WHERE {
              ?actor wdt:P345 "$nmId" .
              ?film wdt:P161 ?actor .
              ?film wdt:P345 ?imdb .
              FILTER(STRSTARTS(?imdb, "tt"))
              OPTIONAL { ?film wdt:P577 ?date }
              BIND(EXISTS { ?film wdt:P31/wdt:P279* wd:Q5398426 } AS ?isTv)
              OPTIONAL { ?film rdfs:label ?frLabel . FILTER(LANG(?frLabel) = "fr") }
              OPTIONAL { ?film rdfs:label ?enLabel . FILTER(LANG(?enLabel) = "en") }
              OPTIONAL { ?film wdt:P1476 ?origTitle }
              BIND(COALESCE(?frLabel, ?enLabel, STR(?origTitle)) AS ?label)
            } GROUP BY ?film ?imdb ORDER BY DESC(?year) LIMIT 40
        """.trimIndent()
        val url = "https://query.wikidata.org/sparql?format=json&query=" + URLEncoder.encode(sparql, Charsets.UTF_8)
        val root = mapper.readTree(app.get(url, headers = wikidataHeaders, timeout = 12).text)
        return root.path("results").path("bindings").mapNotNull { row ->
            val imdb = row.path("imdb").path("value").asText().takeIf { it.startsWith("tt") } ?: return@mapNotNull null
            val title = row.path("title").path("value").asText().trim().takeUnless { Regex("Q\\d+").matches(it) }.orEmpty()
            val year = row.path("year").path("value").asText().take(4).toIntOrNull()
            val isTv = row.path("tv").path("value").asText().equals("true", ignoreCase = true)
            WikidataCredit(imdb, title, year, isTv)
        }
    }

    fun clear() {
        synchronized(cache) { cache.clear() }
        genreCatalogCache.clear()
        personIdentityCache.clear()
        personDetailsCache.clear()
    }
}

package com.moncloudi.providers

import com.moncloudi.core.Logger
import com.moncloudi.core.mapper
import org.graalvm.polyglot.Context
import org.graalvm.polyglot.HostAccess
import org.graalvm.polyglot.PolyglotAccess
import org.graalvm.polyglot.io.IOAccess
import org.graalvm.polyglot.proxy.ProxyExecutable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Nuvio JS plugins engine (PC): runs third-party JavaScript scrapers in an embedded GraalJS
 * sandbox. The plugin contract is `getStreams(tmdbId, mediaType, season, episode)` returning a
 * list of streams (async/await supported).
 *
 * Sandbox: no host classes, no IO, no threads, no native access. The ONLY capability a plugin
 * gets is HTTP through [FetchBridge] (the app's own client, with its timeouts), plus atob/btoa
 * and console.log. The fetch bridge is synchronous under the hood, so a plugin's whole
 * async/await chain resolves as microtasks inside a single eval — no event loop to pump.
 * Limitation: setTimeout/setInterval are not provided (macrotasks); plugins needing them fail
 * with a clear error instead of hanging.
 */
object NuvioEngine {

    data class FetchResponse(val status: Int, val body: String, val headers: Map<String, String> = emptyMap())

    /** The only capability a plugin gets: HTTP through the app's client. */
    fun interface FetchBridge {
        fun fetch(url: String, method: String, headersJson: String, body: String?): FetchResponse
    }

    /** One stream returned by a plugin. */
    data class NuvioStream(
        val name: String,
        val url: String,
        val quality: Int? = null,
        val headers: Map<String, String> = emptyMap(),
    )

    private const val PRELUDE = """
        var console = {
            log: function() { __log(Array.prototype.join.call(arguments, ' ')); },
            warn: function() { __log(Array.prototype.join.call(arguments, ' ')); },
            error: function() { __log(Array.prototype.join.call(arguments, ' ')); }
        };
        function atob(s) { return __atob(String(s)); }
        function btoa(s) { return __btoa(String(s)); }
        async function fetch(url, opts) {
            opts = opts || {};
            var res = JSON.parse(__fetchSync(String(url), String(opts.method || 'GET'),
                JSON.stringify(opts.headers || {}), opts.body !== undefined && opts.body !== null ? String(opts.body) : ''));
            return {
                ok: res.status >= 200 && res.status < 300,
                status: res.status,
                headers: { get: function(n) { return res.headers[String(n).toLowerCase()] || null; } },
                text: async function() { return res.body; },
                json: async function() { return JSON.parse(res.body); }
            };
        }
    """

    /** Runs [block] inside a fresh sandboxed JS context with the fetch bridge injected. */
    fun <T> withContext(fetch: FetchBridge, block: (Context) -> T): T {
        val context = Context.newBuilder("js")
            .allowAllAccess(false)
            .allowHostAccess(HostAccess.NONE)
            .allowIO(IOAccess.NONE)
            .allowCreateThread(false)
            .allowNativeAccess(false)
            .allowPolyglotAccess(PolyglotAccess.NONE)
            // Stock JDKs have no JVMCI: without this the engine logs a performance warning on
            // every context creation. Interpretation is fast enough for small scraper scripts.
            .option("engine.WarnInterpreterOnly", "false")
            .build()
        try {
            val bindings = context.getBindings("js")
            bindings.putMember("__fetchSync", ProxyExecutable { args ->
                val r = fetch.fetch(
                    args[0].asString(), args[1].asString(), args[2].asString(),
                    args[3].asString().ifBlank { null },
                )
                mapper.writeValueAsString(mapOf("status" to r.status, "body" to r.body, "headers" to r.headers))
            })
            bindings.putMember("__log", ProxyExecutable { args ->
                Logger.info("Nuvio JS : ${args[0].asString().take(500)}")
                null
            })
            bindings.putMember("__atob", ProxyExecutable { args ->
                String(java.util.Base64.getDecoder().decode(args[0].asString()), Charsets.UTF_8)
            })
            bindings.putMember("__btoa", ProxyExecutable { args ->
                java.util.Base64.getEncoder().encodeToString(args[0].asString().toByteArray(Charsets.UTF_8))
            })
            context.eval("js", PRELUDE)
            return block(context)
        } finally {
            context.close()
        }
    }

    /** Hard limit for one plugin run: a script stuck in an infinite loop is interrupted. */
    const val DEFAULT_TIMEOUT_MS = 15_000L

    /**
     * Executes a plugin script and calls its getStreams(). Returns the parsed streams.
     * Throws with a clear French message when the plugin fails, returns nothing usable or
     * exceeds [timeoutMs].
     */
    fun getStreams(
        script: String,
        fetch: FetchBridge,
        tmdbId: String,
        mediaType: String,
        season: Int? = null,
        episode: Int? = null,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): List<NuvioStream> {
        // The plugin runs on its own thread so a runaway script (infinite loop) can be stopped:
        // GraalJS aborts guest execution when its host thread is interrupted.
        val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "nuvio-js").apply { isDaemon = true } }
        try {
            val future = executor.submit<List<NuvioStream>> { runPlugin(script, fetch, tmdbId, mediaType, season, episode) }
            try {
                return future.get(timeoutMs, TimeUnit.MILLISECONDS)
            } catch (e: TimeoutException) {
                future.cancel(true)
                error("Le plugin Nuvio a dépassé la limite de ${timeoutMs} ms.")
            } catch (e: ExecutionException) {
                val cause = e.cause
                if (cause is IllegalStateException) throw cause
                error("Plugin Nuvio en erreur : ${cause?.message ?: e.message}")
            }
        } finally {
            executor.shutdownNow()
        }
    }

    /** The actual plugin run, on the calling thread (see [getStreams] for the timeout wrapper). */
    private fun runPlugin(
        script: String,
        fetch: FetchBridge,
        tmdbId: String,
        mediaType: String,
        season: Int?,
        episode: Int?,
    ): List<NuvioStream> = withContext(fetch) { context ->
        context.eval("js", script)
        val bindings = context.getBindings("js")
        if (!bindings.hasMember("getStreams")) error("Le plugin Nuvio ne définit pas de fonction getStreams().")
        // Capture the result as JSON: plain return value or resolved Promise (microtasks drain
        // within this same eval because the fetch bridge is synchronous).
        context.eval("js", """
            var __nuvioResult = null; var __nuvioError = null;
            (function() {
                try {
                    var r = getStreams(${mapper.writeValueAsString(tmdbId)}, ${mapper.writeValueAsString(mediaType)},
                        ${season ?: "null"}, ${episode ?: "null"});
                    if (r && typeof r.then === 'function') {
                        r.then(function(v) { __nuvioResult = JSON.stringify(v === undefined ? null : v); },
                               function(e) { __nuvioError = String(e && e.stack || e); });
                    } else {
                        __nuvioResult = JSON.stringify(r === undefined ? null : r);
                    }
                } catch (e) { __nuvioError = String(e && e.stack || e); }
            })();
        """.trimIndent())
        val error = bindings.getMember("__nuvioError")
        if (error != null && !error.isNull) error("Plugin Nuvio en erreur : ${error.asString().take(300)}")
        val result = bindings.getMember("__nuvioResult")
        if (result == null || result.isNull) error("Le plugin Nuvio n'a retourné aucun stream.")
        val json = result.asString()
        val node = mapper.readTree(json)
        if (!node.isArray) error("Le plugin Nuvio n'a pas retourné une liste de streams.")
        node.mapNotNull { item ->
            val url = item.get("url")?.asText()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            NuvioStream(
                name = item.get("name")?.asText()?.takeIf { it.isNotBlank() } ?: "Nuvio",
                url = url,
                quality = item.get("quality")?.takeIf { it.isNumber }?.asInt(),
                headers = item.get("headers")?.takeIf { it.isObject }?.let { h ->
                    h.fields().asSequence().associate { (k, v) -> k to v.asText() }
                }.orEmpty(),
            )
        }
    }
}

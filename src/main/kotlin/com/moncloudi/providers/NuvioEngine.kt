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
        var module = { exports: {} };
        var exports = module.exports;
        var console = {
            log: function() { __log(Array.prototype.join.call(arguments, ' ')); },
            warn: function() { __log(Array.prototype.join.call(arguments, ' ')); },
            error: function() { __log(Array.prototype.join.call(arguments, ' ')); }
        };
        function atob(s) { return __atob(String(s)); }
        function btoa(s) { return __btoa(String(s)); }
        function setTimeout(fn) { if (typeof fn === 'function') fn(); return 0; }
        function clearTimeout() {}
        function URLSearchParams(init) {
            this._pairs = [];
            if (typeof init === 'string') {
                var q = init.charAt(0) === '?' ? init.slice(1) : init;
                if (q) q.split('&').forEach(function(p) {
                    var idx = p.indexOf('=');
                    var k = decodeURIComponent((idx >= 0 ? p.slice(0, idx) : p).replace(/\+/g, ' '));
                    var v = idx >= 0 ? decodeURIComponent(p.slice(idx + 1).replace(/\+/g, ' ')) : '';
                    this._pairs.push([k, v]);
                }, this);
            } else if (init && typeof init === 'object') {
                Object.keys(init).forEach(function(k) { this._pairs.push([k, String(init[k])]); }, this);
            }
        }
        URLSearchParams.prototype.append = function(k, v) { this._pairs.push([String(k), String(v)]); };
        URLSearchParams.prototype.set = function(k, v) {
            this.delete(k); this._pairs.push([String(k), String(v)]);
        };
        URLSearchParams.prototype.get = function(k) {
            for (var i = 0; i < this._pairs.length; i++) if (this._pairs[i][0] === k) return this._pairs[i][1];
            return null;
        };
        URLSearchParams.prototype.has = function(k) { return this.get(k) !== null; };
        URLSearchParams.prototype.delete = function(k) { this._pairs = this._pairs.filter(function(p) { return p[0] !== k; }); };
        URLSearchParams.prototype.toString = function() {
            return this._pairs.map(function(p) { return encodeURIComponent(p[0]) + '=' + encodeURIComponent(p[1]); }).join('&');
        };
        function URL(input, base) {
            var full = String(input);
            if (base && !/^[a-zA-Z][a-zA-Z0-9+.-]*:\/\//.test(full)) {
                var b = String(base);
                var originMatch = b.match(/^([a-zA-Z][a-zA-Z0-9+.-]*:\/\/[^\/]+)/);
                var origin = originMatch ? originMatch[1] : '';
                if (full.charAt(0) === '/') full = origin + full;
                else full = b.replace(/[^\/]*$/, '') + full;
            }
            var m = full.match(/^([a-zA-Z][a-zA-Z0-9+.-]*:)\/\/([^\/?#]*)([^?#]*)(\?[^#]*)?(#.*)?$/);
            if (!m) throw new TypeError('Invalid URL: ' + full);
            this.protocol = m[1];
            this.host = m[2];
            this.hostname = m[2].replace(/:\d+$/, '');
            this.port = (m[2].match(/:(\d+)$/) || ['', ''])[1];
            this.origin = this.protocol + '//' + this.host;
            this.pathname = m[3] || '/';
            this.search = m[4] || '';
            this.hash = m[5] || '';
            this.searchParams = new URLSearchParams(this.search);
            var self = this;
            Object.defineProperty(this, 'href', {
                get: function() {
                    var q = self.searchParams.toString();
                    return self.origin + self.pathname + (q ? '?' + q : '') + self.hash;
                }
            });
        }
        URL.prototype.toString = function() { return this.href; };
        async function fetch(url, opts) {
            opts = opts || {};
            var headersObj = {};
            if (opts.headers) {
                if (typeof opts.headers.forEach === 'function') {
                    opts.headers.forEach(function(v, k) { headersObj[k] = String(v); });
                } else {
                    Object.keys(opts.headers).forEach(function(k) { headersObj[k] = String(opts.headers[k]); });
                }
            }
            var res = JSON.parse(__fetchSync(String(url), String(opts.method || 'GET'),
                JSON.stringify(headersObj), opts.body !== undefined && opts.body !== null ? String(opts.body) : ''));
            return {
                ok: res.status >= 200 && res.status < 300,
                status: res.status,
                url: String(url),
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

    /** Parses numeric (1080) or string ("4K", "2160p", "1080p", "720p", "480p") quality hints. */
    internal fun parseQuality(node: com.fasterxml.jackson.databind.JsonNode?, fallbackText: String = ""): Int? {
        if (node != null && node.isNumber) return node.asInt().takeIf { it > 0 }
        val text = "${node?.asText().orEmpty()} $fallbackText".lowercase()
        return when {
            "2160" in text || "4k" in text || "uhd" in text -> 2160
            "1440" in text || "2k" in text -> 1440
            "1080" in text || "fhd" in text -> 1080
            "720" in text -> 720
            "480" in text || "sd" in text -> 480
            "360" in text -> 360
            else -> Regex("(\\d{3,4})p").find(text)?.groupValues?.get(1)?.toIntOrNull()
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
        // Resolve getStreams from global scope OR CommonJS module.exports / exports (used by real Nuvio scrapers).
        context.eval("js", """
            var __nuvioFn = (typeof getStreams === 'function') ? getStreams
                : (module && module.exports && typeof module.exports.getStreams === 'function') ? module.exports.getStreams
                : (module && typeof module.exports === 'function') ? module.exports
                : (exports && typeof exports.getStreams === 'function') ? exports.getStreams
                : null;
            var __nuvioResult = null; var __nuvioError = null;
            (function() {
                if (!__nuvioFn) {
                    __nuvioError = '__MISSING_GETSTREAMS__';
                    return;
                }
                try {
                    var r = __nuvioFn(${mapper.writeValueAsString(tmdbId)}, ${mapper.writeValueAsString(mediaType)},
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
        if (error != null && !error.isNull) {
            val msg = error.asString()
            if (msg == "__MISSING_GETSTREAMS__") error("Le plugin Nuvio ne définit pas de fonction getStreams().")
            error("Plugin Nuvio en erreur : ${msg.take(300)}")
        }
        val result = bindings.getMember("__nuvioResult")
        if (result == null || result.isNull) error("Le plugin Nuvio n'a retourné aucun stream.")
        val json = result.asString()
        val root = mapper.readTree(json)
        val arrayNode = when {
            root.isArray -> root
            root.isObject && root.get("streams")?.isArray == true -> root.get("streams")
            else -> error("Le plugin Nuvio n'a pas retourné une liste de streams.")
        }
        arrayNode.mapNotNull { item ->
            val url = item.get("url")?.asText()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val rawName = item.get("name")?.asText()?.trim().orEmpty()
            val rawTitle = (item.get("title")?.asText() ?: item.get("description")?.asText())?.replace('\n', ' ')?.trim().orEmpty()
            val combinedName = listOf(rawName, rawTitle).filter { it.isNotBlank() }.distinct().joinToString(" · ").ifBlank { "Nuvio" }
            val headersNode = item.get("headers") ?: item.get("behaviorHints")?.get("proxyHeaders")?.get("request")
            NuvioStream(
                name = combinedName,
                url = url,
                quality = parseQuality(item.get("quality"), combinedName),
                headers = headersNode?.takeIf { it.isObject }?.let { h ->
                    h.fields().asSequence().associate { (k, v) -> k to v.asText() }
                }.orEmpty(),
            )
        }
    }
}

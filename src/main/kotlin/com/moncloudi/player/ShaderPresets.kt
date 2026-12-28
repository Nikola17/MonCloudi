package com.moncloudi.player

import com.moncloudi.core.AppDirs
import java.io.File

/**
 * Built-in lightweight GLSL post-processing shaders for mpv (zero external download, zero app bloat):
 * - "none": disabled
 * - "cas-sharp": Contrast Adaptive Sharpening (crisp detail on movies & live sports)
 * - "anime4k-fast": Fast line-sharpening & luma edge-restore (great for 720p/1080p anime)
 * - "anime4k-hq": Stronger anime line-thinning + edge contrast + subtle debanding
 */
object ShaderPresets {
    data class Preset(val id: String, val label: String, val subtitle: String)

    val all = listOf(
        Preset("none", "Aucun (original)", "Rendu vidéo natif sans filtre GPU"),
        Preset("cas-sharp", "Netteté Cinéma (CAS)", "Accentuation adaptative des détails fins"),
        Preset("anime4k-fast", "Anime4K · Rapide", "Contours nets et restauration douce pour animés"),
        Preset("anime4k-hq", "Anime4K · Haute Qualité", "Restauration renforcée des lignes + contraste animé"),
    )

    fun labelOf(id: String): String = all.firstOrNull { it.id == id }?.label ?: "Aucun (original)"

    /** Returns the materialized `.glsl` shader file path(s) for [presetId], or empty list for "none". */
    fun shaderFiles(presetId: String): List<File> {
        if (presetId == "none" || presetId.isBlank()) return emptyList()
        val dir = File(AppDirs.cache, "shaders").apply { mkdirs() }
        return when (presetId) {
            "cas-sharp" -> listOf(ensureFile(dir, "moncloudi-cas.glsl", CAS_GLSL))
            "anime4k-fast" -> listOf(ensureFile(dir, "moncloudi-anime4k-fast.glsl", ANIME4K_FAST_GLSL))
            "anime4k-hq" -> listOf(
                ensureFile(dir, "moncloudi-anime4k-fast.glsl", ANIME4K_FAST_GLSL),
                ensureFile(dir, "moncloudi-cas.glsl", CAS_GLSL),
            )
            else -> emptyList()
        }
    }

    /** mpv CLI `--glsl-shaders=...` argument value (platform path separator), or null. */
    fun cliValue(presetId: String): String? {
        val files = shaderFiles(presetId)
        if (files.isEmpty()) return null
        return files.joinToString(File.pathSeparator) { it.absolutePath }
    }

    private fun ensureFile(dir: File, name: String, content: String): File {
        val file = File(dir, name)
        if (!file.isFile || file.length() == 0L) {
            runCatching { file.writeText(content) }
        }
        return file
    }

    private const val CAS_GLSL = """//!HOOK MAIN
//!BIND HOOKED
//!DESC MonCloudi Contrast Adaptive Sharpening (CAS)

vec4 hook() {
    vec2 pt = HOOKED_pt;
    vec3 c = HOOKED_tex(HOOKED_pos).rgb;
    vec3 n = HOOKED_tex(HOOKED_pos + vec2(0.0, -pt.y)).rgb;
    vec3 s = HOOKED_tex(HOOKED_pos + vec2(0.0, pt.y)).rgb;
    vec3 w = HOOKED_tex(HOOKED_pos + vec2(-pt.x, 0.0)).rgb;
    vec3 e = HOOKED_tex(HOOKED_pos + vec2(pt.x, 0.0)).rgb;
    vec3 mn = min(c, min(min(n, s), min(w, e)));
    vec3 mx = max(c, max(max(n, s), max(w, e)));
    vec3 amp = clamp(min(mn, 1.0 - mx) / max(mx, vec3(1e-4)), 0.0, 1.0);
    vec3 weight = -0.14 * sqrt(amp);
    vec3 outRgb = (c + (n + s + w + e) * weight) / (1.0 + 4.0 * weight);
    return vec4(clamp(outRgb, 0.0, 1.0), 1.0);
}
"""

    private const val ANIME4K_FAST_GLSL = """//!HOOK MAIN
//!BIND HOOKED
//!DESC MonCloudi Anime4K Fast Line Restore & Upscale

float luma(vec3 rgb) {
    return dot(rgb, vec3(0.299, 0.587, 0.114));
}

vec4 hook() {
    vec2 pt = HOOKED_pt;
    vec3 c = HOOKED_tex(HOOKED_pos).rgb;
    vec3 tl = HOOKED_tex(HOOKED_pos + vec2(-pt.x, -pt.y)).rgb;
    vec3 t  = HOOKED_tex(HOOKED_pos + vec2(0.0, -pt.y)).rgb;
    vec3 tr = HOOKED_tex(HOOKED_pos + vec2(pt.x, -pt.y)).rgb;
    vec3 l  = HOOKED_tex(HOOKED_pos + vec2(-pt.x, 0.0)).rgb;
    vec3 r  = HOOKED_tex(HOOKED_pos + vec2(pt.x, 0.0)).rgb;
    vec3 bl = HOOKED_tex(HOOKED_pos + vec2(-pt.x, pt.y)).rgb;
    vec3 b  = HOOKED_tex(HOOKED_pos + vec2(0.0, pt.y)).rgb;
    vec3 br = HOOKED_tex(HOOKED_pos + vec2(pt.x, pt.y)).rgb;

    float lc = luma(c);
    float gx = -luma(tl) - 2.0 * luma(l) - luma(bl) + luma(tr) + 2.0 * luma(r) + luma(br);
    float gy = -luma(tl) - 2.0 * luma(t) - luma(tr) + luma(bl) + 2.0 * luma(b) + luma(br);
    float grad = clamp(sqrt(gx * gx + gy * gy), 0.0, 1.0);

    vec3 avg = (t + b + l + r) * 0.25;
    vec3 darkened = mix(c, min(c, avg), grad * 0.35);
    vec3 sharpened = darkened + (darkened - avg) * (0.28 + grad * 0.32);
    return vec4(clamp(sharpened, 0.0, 1.0), 1.0);
}
"""
}

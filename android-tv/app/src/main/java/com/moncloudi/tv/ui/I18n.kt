package com.moncloudi.tv.ui

import android.content.Context
import androidx.compose.material3.LocalTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import com.fasterxml.jackson.module.kotlin.readValue
import com.moncloudi.tv.core.TvStore
import com.moncloudi.tv.core.tvMapper

/**
 * Exact mirror of Desktop I18n.kt using the exact same `i18n/{en,es,de,it,pt,ar}.json` dictionaries
 * (French is the native source language; Arabic mirrors the entire layout RTL).
 */
object TvI18n {
    val languages = listOf(
        "fr" to "Français",
        "en" to "English",
        "es" to "Español",
        "de" to "Deutsch",
        "it" to "Italiano",
        "pt" to "Português",
        "ar" to "العربية",
    )

    private var appContext: Context? = null
    private val loaded = mutableMapOf<String, Map<String, String>>()

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    val current: String
        get() = TvStore.settings.language.takeIf { code -> languages.any { it.first == code } } ?: "fr"

    val rightToLeft: Boolean
        get() = current == "ar"

    private fun dict(lang: String): Map<String, String> {
        if (lang == "fr") return emptyMap()
        return loaded.getOrPut(lang) {
            val ctx = appContext ?: return@getOrPut emptyMap()
            runCatching {
                ctx.assets.open("i18n/$lang.json").use { tvMapper.readValue<Map<String, String>>(it) }
            }.getOrDefault(emptyMap())
        }
    }

    fun tr(text: String): String {
        val lang = current
        if (lang == "fr" || text.isBlank()) return text
        val map = dict(lang)
        map[text]?.let { return it }
        // Support parameterized patterns like "Ma liste (5)" or "Saison 2"
        val paren = Regex("""^(.+?)\s*\((\d+)\)$""").matchEntire(text)
        if (paren != null) {
            map[paren.groupValues[1]]?.let { return "$it (${paren.groupValues[2]})" }
        }
        return text
    }
}

/** Drop-in translated Text composable identical to Desktop's `com.moncloudi.ui.Text`. */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    style: TextStyle = LocalTextStyle.current,
) {
    androidx.compose.material3.Text(
        text = TvI18n.tr(text),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontStyle = fontStyle,
        fontWeight = fontWeight,
        fontFamily = fontFamily,
        letterSpacing = letterSpacing,
        textDecoration = textDecoration,
        textAlign = textAlign,
        lineHeight = lineHeight,
        overflow = overflow,
        softWrap = softWrap,
        maxLines = maxLines,
        minLines = minLines,
        style = style,
    )
}

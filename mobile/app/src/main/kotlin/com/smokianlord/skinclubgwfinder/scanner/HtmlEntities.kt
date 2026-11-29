package com.smokianlord.skinclubgwfinder.scanner

import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object HtmlEntities {
    private val entityRegex = Regex("""&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z][a-zA-Z0-9]+);""")

    private val namedEntities = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to "\u00A0",
        "ndash" to "\u2013",
        "mdash" to "\u2014",
        "lsquo" to "\u2018",
        "rsquo" to "\u2019",
        "ldquo" to "\u201C",
        "rdquo" to "\u201D",
        "euro" to "€",
        "pound" to "£",
        "copy" to "©",
        "reg" to "®",
        "trade" to "™",
        "bull" to "•",
        "middot" to "·"
    )

    fun decode(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        return entityRegex.replace(input) { m ->
            val token = m.groupValues[1]
            when {
                token.startsWith("#x", ignoreCase = true) -> {
                    val code = token.substring(2).toIntOrNull(16)
                    if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
                }
                token.startsWith("#") -> {
                    val code = token.substring(1).toIntOrNull()
                    if (code != null && code in 1..0x10FFFF) String(Character.toChars(code)) else m.value
                }
                else -> namedEntities[token.lowercase()] ?: m.value
            }
        }
    }

    fun urlDecode(input: String?): String {
        if (input.isNullOrEmpty()) return ""
        return try {
            URLDecoder.decode(input, StandardCharsets.UTF_8.name())
        } catch (_: Exception) {
            input
        }
    }
}

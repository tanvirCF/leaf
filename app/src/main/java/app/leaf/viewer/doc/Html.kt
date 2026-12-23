package app.leaf.viewer.doc

import java.util.Locale

/** Made-up origin for images inside a document. Requests to it are answered from the file itself. */
const val DOC_ORIGIN = "https://leaf.invalid/"

internal fun esc(text: String): String {
    val out = StringBuilder(text.length + 16)
    for (c in text) when (c) {
        '&' -> out.append("&amp;")
        '<' -> out.append("&lt;")
        '>' -> out.append("&gt;")
        '"' -> out.append("&quot;")
        '\'' -> out.append("&#39;")
        else -> if (c >= ' ' || c == '\n' || c == '\t') out.append(c)
    }
    return out.toString()
}

private val hexColor = Regex("[0-9A-Fa-f]{6}")

/** Accepts only plain RRGGBB, so nothing from the file can leak into the CSS. */
internal fun cssColor(value: String?): String? = value?.takeIf(hexColor::matches)?.let { "#$it" }

internal fun safeLink(url: String): String? {
    val scheme = url.trim().substringBefore(':', "").lowercase(Locale.ROOT)
    return url.trim().takeIf { scheme in setOf("http", "https", "mailto", "tel") }
}

internal fun num(value: Double): String =
    String.format(Locale.ROOT, "%.3f", value).trimEnd('0').trimEnd('.')

private val webImages = setOf("png", "jpg", "jpeg", "jfif", "gif", "bmp", "webp", "svg")

internal fun imageUrl(path: String): String? =
    path.takeIf { it.substringAfterLast('.').lowercase(Locale.ROOT) in webImages }
        ?.let { DOC_ORIGIN + it.split('/').joinToString("/") { p -> java.net.URLEncoder.encode(p, "UTF-8").replace("+", "%20") } }

internal fun htmlPage(body: String, css: String): String = """<!DOCTYPE html><html><head><meta charset="utf-8">
<meta http-equiv="Content-Security-Policy" content="default-src 'none'; style-src 'unsafe-inline'; img-src $DOC_ORIGIN">
<meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=0.25, maximum-scale=6">
<style>*{box-sizing:border-box}html{-webkit-text-size-adjust:100%}
body{margin:0;background:#fff;color:#1b1d1c;font-family:sans-serif;overflow-wrap:break-word}
img{max-width:100%}a{color:#1f6f54}
.note{margin:24px 20px;color:#5d6461;font-size:14px}
$css</style></head><body>$body</body></html>"""

internal const val PROSE_CSS = """
body{padding:20px 20px 64px;font-size:11pt;line-height:1.5}
table{border-collapse:collapse}td,th{padding:5px 8px;vertical-align:top;text-align:left}
.tw{overflow-x:auto;margin:8px 0}.grid td,.grid th{border:1px solid #c9cecb}
"""

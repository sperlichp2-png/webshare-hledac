package cz.sperlich.webshare

import androidx.compose.ui.graphics.Color
import java.util.Locale

private val CS = Locale("cs", "CZ")

fun humanSize(b: Long): String = when {
    b >= 1L shl 30 -> String.format(CS, "%.1f GB", b / 1073741824.0)
    b >= 1L shl 20 -> String.format(CS, "%.0f MB", b / 1048576.0)
    b >= 1L shl 10 -> String.format(CS, "%.0f kB", b / 1024.0)
    else -> "$b B"
}

fun hms(sec: Long): String {
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) String.format(CS, "%d:%02d:%02d", h, m, s) else String.format(CS, "%d:%02d", m, s)
}

fun daysWord(n: Int) = if (n == 1) "den" else if (n in 2..4) "dny" else "dní"

fun czDate(iso: String): String {
    val p = iso.take(10).split("-")
    return if (p.size == 3) "${p[2].toIntOrNull() ?: p[2]}. ${p[1].toIntOrNull() ?: p[1]}. ${p[0]}" else ""
}

fun qualityColor(q: String) = when (q) {
    "4K" -> Color(0xFF8E24AA)
    "1080p" -> Color(0xFF2E7D32)
    "720p" -> Color(0xFF1565C0)
    "SD" -> Color(0xFFEF6C00)
    else -> Color(0xFF757575)
}

fun langColor(l: String) = when (l) {
    "CZ" -> Color(0xFFD32F2F)
    "CZ tit" -> Color(0xFFAD1457)
    "SK" -> Color(0xFF00897B)
    "EN" -> Color(0xFF1E88E5)
    else -> Color(0xFF757575)
}

fun langName(code: String) = when (code.take(2)) {
    "cs", "cz" -> "CZ"
    "sk", "sl" -> "SK"
    "en" -> "EN"
    "" -> "?"
    else -> code.take(3).uppercase()
}

fun channelsText(ch: Int) = when (ch) {
    0 -> ""
    1 -> "mono"
    2 -> "2.0"
    6 -> "5.1"
    8 -> "7.1"
    else -> "${ch}ch"
}

fun safeFileName(name: String): String =
    name.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(150).ifBlank { "soubor" }

fun mimeFor(item: Item) = when {
    item.isVideo -> "video/*"
    item.isAudio -> "audio/*"
    item.f.type in setOf("jpg", "jpeg", "png", "gif", "webp", "bmp") -> "image/*"
    else -> "*/*"
}

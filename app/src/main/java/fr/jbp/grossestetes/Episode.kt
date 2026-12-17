package fr.jbp.grossestetes

import org.json.JSONObject
import java.util.Locale

/** Une émission intégrale telle que décrite dans le flux RSS. */
data class Episode(
    val guid: String,
    val title: String,
    val pubDateMs: Long,
    val url: String,
    val durationMs: Long,
    val sizeBytes: Long = 0L,
    /** Invités : « Avec Gérard Jugnot, Eric Laugérias… » */
    val guests: String = "",
) {
    /** "Vendredi 27 novembre 2026" -> "Vendredi 27 novembre" (affichage) */
    fun displayTitle(): String = shortTitle().replace(Regex("\\s+\\d{4}$"), "")

    /** "L'INTÉGRALE - Émission du vendredi 27 novembre 2026" -> "Vendredi 27 novembre 2026" */
    fun shortTitle(): String {
        val match = Regex("(?i)mission du\\s+(.+)$").find(title)
        val text = match?.groupValues?.get(1)?.trim() ?: title
        return text.replaceFirstChar { it.titlecase(Locale.FRANCE) }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("guid", guid)
        .put("title", title)
        .put("pub", pubDateMs)
        .put("url", url)
        .put("dur", durationMs)
        .put("size", sizeBytes)
        .put("guests", guests)

    companion object {
        fun fromJson(o: JSONObject) = Episode(
            guid = o.getString("guid"),
            title = o.getString("title"),
            pubDateMs = o.getLong("pub"),
            url = o.getString("url"),
            durationMs = o.optLong("dur", 0L),
            sizeBytes = o.optLong("size", 0L),
            guests = o.optString("guests", ""),
        )
    }
}

/** 5821000 -> "1:37:01" */
fun formatClock(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total / 60) % 60
    val s = total % 60
    return if (h > 0) String.format(Locale.FRANCE, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.FRANCE, "%d:%02d", m, s)
}

/** 5821000 -> "1 h 37" ; 2700000 -> "45 min" */
fun formatHuman(ms: Long): String {
    val totalMin = ms.coerceAtLeast(0) / 60000
    val h = totalMin / 60
    val m = totalMin % 60
    return if (h > 0) String.format(Locale.FRANCE, "%d h %02d", h, m) else "$m min"
}

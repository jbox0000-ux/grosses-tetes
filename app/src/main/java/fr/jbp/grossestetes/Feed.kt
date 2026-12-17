package fr.jbp.grossestetes

import android.text.Html
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.text.Normalizer
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Lecture du flux RSS public des Grosses Têtes et tri des épisodes. */
object Feed {
    const val FEED_URL =
        "https://feeds.audiomeans.fr/feed/d7c6111b-04c1-46bc-b74c-d941a90d37fb.xml"

    private val PARIS: ZoneId = ZoneId.of("Europe/Paris")

    /** Renvoie uniquement les intégrales du lundi au vendredi, la plus récente en premier. */
    fun fetch(): List<Episode> {
        val conn = Http.open(FEED_URL)
        try {
            return conn.inputStream.use { parse(it) }
                .filter { isWeekdayIntegrale(it) }
                .sortedByDescending { it.pubDateMs }
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Garde : "L'INTÉGRALE - Émission du lundi 23 novembre 2026"
     * Écarte : best-of du week-end, best-of de l'été, extraits, pépites, blagues, etc.
     */
    fun isWeekdayIntegrale(ep: Episode): Boolean {
        val t = normalize(ep.title)
        if (!t.contains("INTEGRALE")) return false
        if (!t.contains("EMISSION DU")) return false
        if (t.contains("BEST OF") || t.contains("REDIFF")) return false
        val day = Instant.ofEpochMilli(ep.pubDateMs).atZone(PARIS).dayOfWeek
        return day != DayOfWeek.SATURDAY && day != DayOfWeek.SUNDAY
    }

    private fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{M}"), "")
            .uppercase()

    fun parse(input: InputStream): List<Episode> {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(input, null)

        val out = mutableListOf<Episode>()
        var inItem = false
        var title = ""
        var guid = ""
        var pub = ""
        var url = ""
        var dur = ""
        var size = 0L
        var desc = ""
        var summary = ""

        var event = p.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                when (p.name) {
                    "item" -> {
                        inItem = true
                        title = ""; guid = ""; pub = ""; url = ""; dur = ""; size = 0L
                        desc = ""; summary = ""
                    }
                    "title" -> if (inItem) title = p.nextText().trim()
                    "guid" -> if (inItem) guid = p.nextText().trim()
                    "pubDate" -> if (inItem) pub = p.nextText().trim()
                    "itunes:duration" -> if (inItem) dur = p.nextText().trim()
                    "description" -> if (inItem) desc = readAllText(p)
                    "itunes:summary" -> if (inItem) summary = readAllText(p)
                    "enclosure" -> if (inItem) {
                        url = p.getAttributeValue(null, "url") ?: ""
                        size = p.getAttributeValue(null, "length")?.toLongOrNull() ?: 0L
                    }
                }
            } else if (event == XmlPullParser.END_TAG && p.name == "item") {
                inItem = false
                val date = parseDate(pub)
                if (url.isNotEmpty() && date > 0) {
                    val guests = guestsFrom(summary).ifEmpty { guestsFrom(desc) }
                    out += Episode(guid.ifEmpty { url }, title, date, url, parseDuration(dur), size, guests)
                }
            }
            event = p.next()
        }
        return out
    }

    /** Lit tout le texte d'une balise, même si elle contient d'autres balises. */
    private fun readAllText(p: XmlPullParser): String {
        val sb = StringBuilder()
        var depth = 1
        while (depth > 0) {
            when (p.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.TEXT -> sb.append(p.text)
                XmlPullParser.END_DOCUMENT -> return sb.toString()
            }
        }
        return sb.toString()
    }

    /**
     * Le descriptif d'une intégrale commence par la liste des invités :
     * « Avec Gérard Jugnot, Eric Laugérias, … et Michel Fau ! Retrouvez tous les jours… »
     * On ne garde que cette phrase.
     */
    fun guestsFrom(raw: String): String {
        if (raw.isBlank()) return ""
        val plain = Html.fromHtml(raw, Html.FROM_HTML_MODE_LEGACY).toString()
            .replace(Regex("\\s+"), " ").trim()
        val m = Regex("(?i)\\bavec\\b[^!?]*").find(plain) ?: return ""
        return m.value.substringBefore("Retrouvez").trim().trimEnd(',', ' ', '.')
    }

    private fun parseDate(s: String): Long = try {
        ZonedDateTime.parse(s, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli()
    } catch (e: Exception) {
        0L
    }

    /** "01:37:19" ou "08:47" ou "5839" -> millisecondes */
    private fun parseDuration(s: String): Long {
        if (s.isBlank()) return 0L
        val parts = s.split(":").map { it.trim().toLongOrNull() ?: return 0L }
        return parts.fold(0L) { acc, v -> acc * 60 + v } * 1000
    }
}

/** Connexion HTTP qui suit les redirections (y compris vers un autre serveur). */
object Http {
    private const val USER_AGENT = "GrossesTetesPerso/0.1 (Android)"

    fun open(url: String): HttpURLConnection {
        var current = URL(url)
        repeat(6) {
            val c = current.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            c.setRequestProperty("User-Agent", USER_AGENT)
            val code = c.responseCode
            if (code in 300..399) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location == null) throw IOException("Redirection sans adresse")
                current = URL(current, location)
                return@repeat
            }
            if (code !in 200..299) {
                c.disconnect()
                throw IOException("Erreur HTTP $code")
            }
            return c
        }
        throw IOException("Trop de redirections")
    }
}

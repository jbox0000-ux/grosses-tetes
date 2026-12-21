package fr.jbp.grossestetes

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Tout ce que l'appli mémorise : liste des émissions, position d'écoute de chacune,
 * émission en cours, fichiers téléchargés.
 *
 * Les positions d'écoute sont dans un petit fichier à part, écrit de façon
 * synchrone (commit) : même si l'appli est tuée ou le téléphone s'éteint,
 * la dernière position enregistrée est bien sur le disque.
 */
class Store(context: Context) {
    private val app = context.applicationContext
    val prefs: SharedPreferences = app.getSharedPreferences("grossestetes", Context.MODE_PRIVATE)
    private val positions: SharedPreferences = app.getSharedPreferences("positions", Context.MODE_PRIVATE)
    private val dir: File = File(app.filesDir, "episodes").apply { mkdirs() }

    // ---------- Liste des émissions (la plus récente en premier) ----------

    fun episodes(): List<Episode> {
        val raw = prefs.getString(KEY_EPISODES, null) ?: return emptyList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { Episode.fromJson(a.getJSONObject(it)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun saveEpisodes(list: List<Episode>) {
        val a = JSONArray()
        list.forEach { a.put(it.toJson()) }
        prefs.edit()
            .putString(KEY_EPISODES, a.toString())
            .putLong(KEY_LAST_REFRESH, System.currentTimeMillis())
            .apply()
    }

    fun episode(guid: String): Episode? = episodes().firstOrNull { it.guid == guid }

    val lastRefresh: Long get() = prefs.getLong(KEY_LAST_REFRESH, 0L)

    // ---------- Suivi de lecture (écriture immédiate sur le disque) ----------

    fun position(guid: String): Long = positions.getLong("pos_$guid", 0L)

    fun savePosition(guid: String, ms: Long) {
        positions.edit()
            .putLong("pos_$guid", ms.coerceAtLeast(0L))
            .putString(KEY_CURRENT, guid)
            .commit()
    }

    fun isFinished(guid: String): Boolean = positions.getBoolean("done_$guid", false)

    fun setFinished(guid: String, done: Boolean) {
        positions.edit().putBoolean("done_$guid", done).commit()
    }

    /** Écoutée : marquée finie, ou arrêtée dans la dernière minute (générique de fin). */
    fun isDone(ep: Episode): Boolean {
        if (isFinished(ep.guid)) return true
        return ep.durationMs > 120_000 && position(ep.guid) > ep.durationMs - 60_000
    }

    var currentGuid: String?
        get() = positions.getString(KEY_CURRENT, null)
        set(value) {
            positions.edit().putString(KEY_CURRENT, value).commit()
        }

    var status: String
        get() = prefs.getString(KEY_STATUS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_STATUS, value).apply()

    /**
     * L'émission à lancer quand on ouvre l'appli :
     * - celle en cours si elle n'est pas finie (reprise là où on s'est arrêté) ;
     * - sinon l'émission suivante dans l'ordre de diffusion ;
     * - au tout premier lancement : la plus récente.
     * Renvoie null s'il n'y a rien de nouveau.
     */
    fun resumeTarget(): Episode? {
        val eps = episodes()
        if (eps.isEmpty()) return null
        val cur = currentGuid?.let { g -> eps.firstOrNull { it.guid == g } }
            ?: return eps.firstOrNull { !isDone(it) }
        if (!isDone(cur)) return cur
        return eps.filter { it.pubDateMs > cur.pubDateMs && !isDone(it) }
            .minByOrNull { it.pubDateMs }
    }

    /** L'émission qui sert de repère pour le cache : celle à reprendre, sinon la dernière écoutée. */
    private fun anchor(): Episode? =
        resumeTarget() ?: currentGuid?.let { episode(it) } ?: episodes().firstOrNull()

    // ---------- Fichiers : cache glissant ----------

    fun file(guid: String) = File(dir, safeName(guid) + ".mp3")

    fun isDownloaded(guid: String) = file(guid).exists()

    /** Le fichier local s'il est téléchargé, sinon l'adresse internet (lecture en direct). */
    fun uriFor(ep: Episode): Uri? {
        val f = file(ep.guid)
        return if (f.exists()) Uri.fromFile(f) else null // jamais de lecture en ligne
    }

    /**
     * Cache glissant autour de l'émission en cours (n) :
     * n, puis n+1, n+2, n+3 (les suivantes), puis n-1 (la précédente).
     *
     * En cas de retard, on télécharge aussi au-delà de n+3 toute émission non écoutée
     * qui va bientôt disparaître du flux (parmi les AT_RISK plus anciennes du flux),
     * et on garde celles qui en ont déjà disparu : aucune émission n'est perdue.
     *
     * Tout le reste (n-2 et avant) est supprimé par cleanup().
     */
    fun downloadTargets(): List<Episode> {
        val chrono = episodes().sortedBy { it.pubDateMs } // de la plus ancienne à la plus récente
        val a = anchor() ?: return emptyList()
        val i = chrono.indexOfFirst { it.guid == a.guid }
        if (i < 0) return listOf(a)
        val base = listOf(i, i + 1, i + 2, i + 3)
        val atRisk = prefs.getStringSet(KEY_AT_RISK, emptySet()) ?: emptySet()
        val inFeed = prefs.getStringSet(KEY_FEED_GUIDS, emptySet()) ?: emptySet()
        val rescue = ((i + 4) until chrono.size).filter { j ->
            val ep = chrono[j]
            !isDone(ep) && (ep.guid in atRisk || ep.guid !in inFeed)
        }
        return (base + rescue + listOf(i - 1)).distinct()
            .filter { it in chrono.indices }.map { chrono[it] }
    }

    /** Mémorise quelles émissions sont dans le flux, et lesquelles vont bientôt en sortir. */
    fun saveFeedInfo(feed: List<Episode>) {
        val oldestFirst = feed.sortedBy { it.pubDateMs }
        prefs.edit()
            .putStringSet(KEY_FEED_GUIDS, feed.map { it.guid }.toSet())
            .putStringSet(KEY_AT_RISK, oldestFirst.take(AT_RISK).map { it.guid }.toSet())
            .apply()
    }

    /** Date de la plus ancienne émission conservée (n-1) : rien d'antérieur n'est gardé. */
    val floorMs: Long get() = positions.getLong(KEY_FLOOR, 0L)

    /**
     * Pas d'historique avant n-1 : les émissions n-2 et antérieures n'apparaissent plus
     * dans « Mes émissions », leur position d'écoute est oubliée et leur fichier supprimé.
     * Elles restent proposées dans le menu « Choisir l'émission en cours ».
     */
    fun pruneHistory() {
        val chrono = episodes().sortedBy { it.pubDateMs }
        val a = anchor() ?: return
        val i = chrono.indexOfFirst { it.guid == a.guid }
        if (i < 0) return
        val floor = maxOf(floorMs, chrono[maxOf(i - 1, 0)].pubDateMs)
        forgetBefore(floor)
        cleanup()
    }

    private fun forgetBefore(floor: Long) {
        val edit = positions.edit().putLong(KEY_FLOOR, floor)
        episodes().filter { it.pubDateMs < floor }
            .forEach { edit.remove("pos_${it.guid}").remove("done_${it.guid}") }
        edit.commit()
    }

    /** « Mes émissions » : de n-1 à la plus récente (la plus récente en premier). */
    fun visibleEpisodes(): List<Episode> = episodes().filter { it.pubDateMs >= floorMs }

    /**
     * Choix manuel de l'émission en cours (menu), sans limite de date.
     * La liste se recale : elle commence à l'émission qui la précède (n-1).
     */
    fun chooseCurrent(guid: String) {
        val chrono = episodes().sortedBy { it.pubDateMs }
        val i = chrono.indexOfFirst { it.guid == guid }
        if (i < 0) return
        if (isFinished(guid)) setFinished(guid, false)
        currentGuid = guid
        forgetBefore(chrono[maxOf(i - 1, 0)].pubDateMs)
    }

    /** Marque une émission écoutée (ou de nouveau non écoutée), sans changer l'émission en cours. */
    fun markDone(guid: String, done: Boolean) {
        positions.edit()
            .putBoolean("done_$guid", done)
            .putLong("pos_$guid", 0L)
            .commit()
    }

    /** L'émission suivante dans l'ordre de diffusion, pas encore écoutée. */
    fun nextAfter(ep: Episode): Episode? =
        episodes().filter { it.pubDateMs > ep.pubDateMs && !isDone(it) }.minByOrNull { it.pubDateMs }

    /** Part écoutée, de 0 à 100. */
    fun percent(ep: Episode): Int {
        if (isDone(ep)) return 100
        if (ep.durationMs <= 0) return 0
        return ((position(ep.guid) * 100) / ep.durationMs).toInt().coerceIn(0, 99)
    }

    /** n-1, n, n+1, n+2, n+3 autour d'une émission. */
    fun windowAround(guid: String): List<Episode> {
        val chrono = episodes().sortedBy { it.pubDateMs }
        val i = chrono.indexOfFirst { it.guid == guid }
        if (i < 0) return emptyList()
        return listOf(i - 1, i, i + 1, i + 2, i + 3).filter { it in chrono.indices }.map { chrono[it] }
    }

    // ---------- Retour à l'endroit quitté (10 minutes) ----------

    data class ReturnOffer(val guid: String, val positionMs: Long, val untilMs: Long)

    fun offerReturn(guid: String, positionMs: Long) {
        positions.edit()
            .putString(KEY_RET_GUID, guid)
            .putLong(KEY_RET_POS, positionMs)
            .putLong(KEY_RET_UNTIL, System.currentTimeMillis() + RETURN_MS)
            .commit()
        log("Retour proposé : ${episode(guid)?.displayTitle() ?: guid} à ${formatClock(positionMs)}")
    }

    /** L'offre de retour en cours, ou null si aucune (ou expirée). */
    fun returnOffer(): ReturnOffer? {
        val guid = positions.getString(KEY_RET_GUID, null) ?: return null
        val until = positions.getLong(KEY_RET_UNTIL, 0L)
        if (System.currentTimeMillis() >= until) return null
        return ReturnOffer(guid, positions.getLong(KEY_RET_POS, 0L), until)
    }

    fun clearReturn() {
        positions.edit().remove(KEY_RET_GUID).remove(KEY_RET_POS).remove(KEY_RET_UNTIL).commit()
    }

    // ---------- Reprise : recul de 3 s, ou 15 s après plus d'une heure de pause ----------

    var pausedAt: Long
        get() = positions.getLong(KEY_PAUSED_AT, 0L)
        set(value) {
            positions.edit().putLong(KEY_PAUSED_AT, value).commit()
        }

    fun resumeBackMs(): Long {
        val p = pausedAt
        return if (p > 0 && System.currentTimeMillis() - p > 3_600_000L) 15_000L else 3_000L
    }

    // ---------- Place libre ----------

    fun freeBytes(): Long = try {
        android.os.StatFs(app.filesDir.path).availableBytes
    } catch (e: Exception) {
        Long.MAX_VALUE
    }

    // ---------- Journal des 50 derniers événements ----------

    fun log(message: String) {
        synchronized(LOG_LOCK) {
            try {
                val f = File(app.filesDir, "journal.txt")
                val stamp = java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale.FRANCE)
                    .format(java.util.Date())
                val lines = (if (f.exists()) f.readLines() else emptyList()) + "$stamp  $message"
                f.writeText(lines.takeLast(50).joinToString("\n"))
            } catch (e: Exception) {
                // le journal ne doit jamais faire planter l'appli
            }
        }
    }

    /** Du plus récent au plus ancien. */
    fun journal(): List<String> = synchronized(LOG_LOCK) {
        try {
            val f = File(app.filesDir, "journal.txt")
            if (f.exists()) f.readLines().filter { it.isNotBlank() }.reversed() else emptyList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    // ---------- Nouvelle version disponible ----------

    var updateCode: Int
        get() = prefs.getInt(KEY_UPD_CODE, 0)
        set(value) = prefs.edit().putInt(KEY_UPD_CODE, value).apply()
    var updateName: String
        get() = prefs.getString(KEY_UPD_NAME, "") ?: ""
        set(value) = prefs.edit().putString(KEY_UPD_NAME, value).apply()
    var updateUrl: String
        get() = prefs.getString(KEY_UPD_URL, "") ?: ""
        set(value) = prefs.edit().putString(KEY_UPD_URL, value).apply()
    var updateCheckedAt: Long
        get() = prefs.getLong(KEY_UPD_AT, 0L)
        set(value) = prefs.edit().putLong(KEY_UPD_AT, value).apply()

    // ---------- Minuteur de sommeil ----------

    /** Heure d'arrêt (ms) ou 0 si pas de minuteur en minutes. */
    var sleepEnd: Long
        get() = prefs.getLong(KEY_SLEEP_END, 0L)
        set(value) = prefs.edit().putLong(KEY_SLEEP_END, value).apply()

    /** Arrêt à la fin de l'émission en cours. */
    var sleepEndOfEpisode: Boolean
        get() = prefs.getBoolean(KEY_SLEEP_EOE, false)
        set(value) = prefs.edit().putBoolean(KEY_SLEEP_EOE, value).apply()

    // ---------- Téléchargement en cours (pour l'affichage) ----------

    fun setDownloading(guid: String?, pct: Int) {
        prefs.edit().putString(KEY_DL, if (guid == null) "" else "$guid|$pct").apply()
    }

    /** (guid, pourcentage) de l'émission en cours de téléchargement, ou null. */
    fun downloading(): Pair<String, Int>? {
        val raw = prefs.getString(KEY_DL, "") ?: ""
        val cut = raw.lastIndexOf('|')
        if (cut <= 0) return null
        return raw.substring(0, cut) to (raw.substring(cut + 1).toIntOrNull() ?: 0)
    }

    /** Place occupée par les émissions téléchargées, en Mo. */
    fun cacheMb(): Long = (dir.listFiles()?.filter { it.name.endsWith(".mp3") }
        ?.sumOf { it.length() } ?: 0L) / 1_000_000

    fun fileCount(): Int = dir.listFiles()?.count { it.name.endsWith(".mp3") } ?: 0

    /** Supprime tout ce qui n'est pas dans le cache glissant (n-2 et avant, au-delà de n+3). */
    fun cleanup() {
        val keep = downloadTargets().map { safeName(it.guid) }.toMutableSet()
        currentGuid?.let { keep += safeName(it) }
        // Pendant les 10 min où le retour est proposé : on garde le cache de l'émission quittée.
        returnOffer()?.let { r -> windowAround(r.guid).forEach { keep += safeName(it.guid) } }
        val busy = synchronized(IN_PROGRESS) { IN_PROGRESS.map { safeName(it) }.toSet() }
        val titles = episodes().associateBy { safeName(it.guid) }
        dir.listFiles()?.forEach { f ->
            val base = f.name.removeSuffix(".part").removeSuffix(".mp3")
            if (base !in keep && base !in busy) {
                f.delete()
                if (f.name.endsWith(".mp3")) log("Supprimée : ${titles[base]?.displayTitle() ?: base}")
            }
        }
    }

    fun notifyFilesChanged() {
        prefs.edit().putLong(KEY_FILES, System.currentTimeMillis()).apply()
    }

    /** Télécharge dans un fichier temporaire puis le renomme : jamais de fichier à moitié écrit. */
    fun download(ep: Episode, onProgress: (Int) -> Unit) {
        val target = file(ep.guid)
        if (target.exists()) return
        // Une même émission n'est jamais téléchargée deux fois en même temps :
        // si une autre tâche s'en occupe déjà, on attend qu'elle ait fini.
        while (true) {
            val mine = synchronized(IN_PROGRESS) { IN_PROGRESS.add(ep.guid) }
            if (mine) break
            Thread.sleep(1_000)
            if (target.exists()) return
        }
        try {
            downloadLocked(ep, target, onProgress)
        } finally {
            synchronized(IN_PROGRESS) { IN_PROGRESS.remove(ep.guid) }
        }
    }

    private fun downloadLocked(ep: Episode, target: File, onProgress: (Int) -> Unit) {
        if (target.exists()) return
        val part = File(dir, target.name + ".part")
        val conn = Http.open(ep.url)
        try {
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress((done * 100 / total).toInt())
                    }
                    out.fd.sync()
                }
            }
            if (total > 0 && done < total) throw IOException("téléchargement incomplet")
            if (!part.renameTo(target)) throw IOException("impossible d'enregistrer le fichier")
        } catch (e: Exception) {
            part.delete()
            throw e
        } finally {
            conn.disconnect()
        }
    }

    private fun safeName(guid: String) = guid.replace(Regex("[^A-Za-z0-9._-]"), "_")

    companion object {
        const val KEY_EPISODES = "episodes"
        const val KEY_LAST_REFRESH = "last_refresh"
        const val KEY_CURRENT = "current"
        const val KEY_AT_RISK = "at_risk"
        const val KEY_FEED_GUIDS = "feed_guids"
        const val KEY_FLOOR = "floor"
        const val KEY_DL = "downloading"
        const val KEY_SLEEP_END = "sleep_end"
        const val KEY_SLEEP_EOE = "sleep_eoe"
        const val KEY_RET_GUID = "ret_guid"
        const val KEY_RET_POS = "ret_pos"
        const val KEY_RET_UNTIL = "ret_until"
        const val KEY_PAUSED_AT = "paused_at"
        const val KEY_UPD_CODE = "upd_code"
        const val KEY_UPD_NAME = "upd_name"
        const val KEY_UPD_URL = "upd_url"
        const val KEY_UPD_AT = "upd_at"
        const val RETURN_MS = 10 * 60_000L
        private val LOG_LOCK = Any()
        private val IN_PROGRESS = mutableSetOf<String>()

        /** Nombre d'émissions les plus anciennes du flux considérées « sur le départ ». */
        const val AT_RISK = 3
        const val KEY_STATUS = "status"
        const val KEY_FILES = "files"
    }
}

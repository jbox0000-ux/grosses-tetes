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
 */
class Store(context: Context) {
    private val app = context.applicationContext
    val prefs: SharedPreferences = app.getSharedPreferences("grossestetes", Context.MODE_PRIVATE)
    private val dir: File = File(app.filesDir, "episodes").apply { mkdirs() }

    // ---------- Liste des émissions ----------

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

    // ---------- Position d'écoute ----------

    fun position(guid: String): Long = prefs.getLong("pos_$guid", 0L)

    fun savePosition(guid: String, ms: Long) {
        prefs.edit().putLong("pos_$guid", ms.coerceAtLeast(0L)).apply()
    }

    fun isFinished(guid: String): Boolean = prefs.getBoolean("done_$guid", false)

    fun setFinished(guid: String, done: Boolean) {
        prefs.edit().putBoolean("done_$guid", done).apply()
    }

    var currentGuid: String?
        get() = prefs.getString(KEY_CURRENT, null)
        set(value) = prefs.edit().putString(KEY_CURRENT, value).apply()

    var autoPlay: Boolean
        get() = prefs.getBoolean(KEY_AUTOPLAY, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTOPLAY, value).apply()

    var status: String
        get() = prefs.getString(KEY_STATUS, "") ?: ""
        set(value) = prefs.edit().putString(KEY_STATUS, value).apply()

    /**
     * L'émission à lancer quand on ouvre l'appli :
     * - celle en cours si elle n'est pas finie (reprise là où on s'est arrêté) ;
     * - sinon l'émission qui suit (la plus ancienne non écoutée, plus récente que celle finie) ;
     * - au tout premier lancement : la plus récente.
     * Renvoie null s'il n'y a rien de nouveau.
     */
    fun resumeTarget(): Episode? {
        val eps = episodes()
        if (eps.isEmpty()) return null
        val cur = currentGuid?.let { g -> eps.firstOrNull { it.guid == g } }
            ?: return eps.firstOrNull { !isFinished(it.guid) }
        if (!isFinished(cur.guid)) return cur
        return eps.filter { it.pubDateMs > cur.pubDateMs && !isFinished(it.guid) }
            .minByOrNull { it.pubDateMs }
    }

    // ---------- Fichiers ----------

    fun file(guid: String) = File(dir, safeName(guid) + ".mp3")

    fun isDownloaded(guid: String) = file(guid).exists()

    /** Le fichier local s'il est téléchargé, sinon l'adresse internet (lecture en direct). */
    fun uriFor(ep: Episode): Uri {
        val f = file(ep.guid)
        return if (f.exists()) Uri.fromFile(f) else Uri.parse(ep.url)
    }

    /** Ce qu'il faut avoir sur le téléphone : l'émission à reprendre et la plus récente. */
    fun downloadTargets(): List<Episode> {
        val result = linkedSetOf<Episode>()
        resumeTarget()?.let { result += it }
        episodes().firstOrNull()?.let { if (!isFinished(it.guid)) result += it }
        return result.toList()
    }

    /** Supprime les fichiers des émissions déjà écoutées ou trop anciennes. */
    fun cleanup() {
        val keep = mutableSetOf<String>()
        currentGuid?.let { keep += safeName(it) }
        resumeTarget()?.let { keep += safeName(it.guid) }
        episodes().take(5).filter { !isFinished(it.guid) }.forEach { keep += safeName(it.guid) }
        dir.listFiles()?.forEach { f ->
            val stale = f.name.endsWith(".part") ||
                (f.name.endsWith(".mp3") && f.nameWithoutExtension !in keep)
            if (stale) f.delete()
        }
    }

    fun notifyFilesChanged() {
        prefs.edit().putLong(KEY_FILES, System.currentTimeMillis()).apply()
    }

    /** Télécharge dans un fichier temporaire puis le renomme : jamais de fichier à moitié écrit. */
    fun download(ep: Episode, onProgress: (Int) -> Unit) {
        val target = file(ep.guid)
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
        const val KEY_AUTOPLAY = "autoplay"
        const val KEY_STATUS = "status"
        const val KEY_FILES = "files"
    }
}

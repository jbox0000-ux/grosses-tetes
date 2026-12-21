package fr.jbp.grossestetes

import android.content.Context
import android.net.ConnectivityManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * Tâche de fond, deux usages :
 * - mise à jour normale : relit le flux, met à jour la liste, télécharge le cache glissant ;
 * - téléchargement prioritaire (KEY_ONLY) : une seule émission, celle que tu veux écouter
 *   tout de suite, sur n'importe quel réseau, sans attendre la mise à jour normale.
 */
class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val only = inputData.getString(KEY_ONLY)
        return if (only != null) {
            withContext(Dispatchers.IO) { downloadOnly(only) }
        } else {
            LOCK.withLock { withContext(Dispatchers.IO) { refresh() } }
        }
    }

    /** Téléchargement prioritaire d'une émission, sur n'importe quel réseau. */
    private fun downloadOnly(guid: String): Result {
        val store = Store(applicationContext)
        val ep = store.episode(guid) ?: return Result.success()
        if (store.isDownloaded(guid)) {
            store.notifyFilesChanged()
            return Result.success()
        }
        if (store.freeBytes() < ep.sizeBytes + MARGIN_BYTES) {
            store.status = "Place insuffisante sur le téléphone pour ${ep.displayTitle()}"
            store.log("Place insuffisante pour ${ep.displayTitle()}")
            return Result.failure()
        }
        return try {
            store.log("Téléchargement prioritaire : ${ep.displayTitle()}")
            var last = -5
            store.download(ep) { pct ->
                if (pct >= last + 5) {
                    last = pct
                    store.setDownloading(ep.guid, pct)
                    store.status = "Téléchargement : ${ep.displayTitle()} ($pct %)"
                }
            }
            store.setDownloading(null, 0)
            store.log("Téléchargée : ${ep.displayTitle()}")
            store.status = "Prête : ${ep.displayTitle()}"
            store.notifyFilesChanged()
            Result.success()
        } catch (e: Exception) {
            store.setDownloading(null, 0)
            store.log("Échec du téléchargement de ${ep.displayTitle()} : ${e.message ?: e.javaClass.simpleName}")
            store.status = "Échec du téléchargement de ${ep.displayTitle()} (nouvel essai)"
            if (runAttemptCount < 5) Result.retry() else Result.failure()
        }
    }

    private fun refresh(): Result {
        val store = Store(applicationContext)
        return try {
            store.setDownloading(null, 0) // efface un éventuel téléchargement interrompu
            store.status = "Mise à jour de la liste…"
            val fresh = Feed.fetch()
            if (fresh.isNotEmpty()) {
                store.saveFeedInfo(fresh)
                // On garde les émissions sorties du flux si elles sont téléchargées
                // (ou en cours) : rien n'est perdu en cas de retard.
                val cur = store.currentGuid
                val keptOld = store.episodes().filter { old ->
                    fresh.none { it.guid == old.guid } &&
                        (old.guid == cur || store.isDownloaded(old.guid))
                }
                val before = store.episodes().map { it.guid }.toSet()
                store.saveEpisodes((fresh + keptOld).sortedByDescending { it.pubDateMs })
                fresh.filter { it.guid !in before && before.isNotEmpty() }
                    .forEach { store.log("Nouvelle intégrale : ${it.displayTitle()}") }
                store.pruneHistory() // rien avant n-1
            }

            val force = inputData.getBoolean(KEY_FORCE, false)
            val allowDownload = force || isUnmetered()
            val failed = mutableListOf<String>()
            var lowSpace = false
            if (allowDownload) {
                store.cleanup() // libère d'abord la place (n-2 et avant)
                val start = System.currentTimeMillis()
                var targets = store.downloadTargets() // l'émission en cours d'abord
                if (store.freeBytes() < LOW_SPACE_BYTES) {
                    // Peu de place : seulement l'émission en cours et la suivante.
                    lowSpace = true
                    targets = targets.take(2)
                    store.log("Moins de 1 Go libre : seules l'émission en cours et la suivante sont téléchargées")
                }
                for (ep in targets) {
                    if (isStopped) break
                    if (store.isDownloaded(ep.guid)) continue
                    if (store.freeBytes() < ep.sizeBytes + MARGIN_BYTES) {
                        lowSpace = true
                        break
                    }
                    // Android limite une tâche de fond à 10 min : au-delà de 6 min,
                    // on passe la main à une nouvelle tâche qui continue la suite.
                    if (System.currentTimeMillis() - start > 6 * 60_000L) {
                        App.refreshNow(applicationContext, force)
                        break
                    }
                    var last = -5
                    try {
                        store.download(ep) { pct ->
                            if (pct >= last + 5) {
                                last = pct
                                store.setDownloading(ep.guid, pct)
                                store.status = "Téléchargement : ${ep.displayTitle()} ($pct %)"
                            }
                        }
                        store.log("Téléchargée : ${ep.displayTitle()}")
                    } catch (e: Exception) {
                        store.setDownloading(null, 0)
                        failed += ep.displayTitle()
                        store.log("Échec du téléchargement de ${ep.displayTitle()} : ${e.message ?: e.javaClass.simpleName}")
                        continue // un échec ne bloque pas les autres émissions
                    }
                    store.setDownloading(null, 0)
                    store.notifyFilesChanged()
                }
                store.cleanup()
                store.notifyFilesChanged()
            }

            val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            store.status = when {
                fresh.isEmpty() -> "Aucune intégrale de la semaine dans le flux pour l'instant ($time)"
                lowSpace -> "Moins de 1 Go libre : seules l'émission en cours et la suivante sont gardées ($time)"
                !allowDownload -> "Liste à jour à $time (téléchargement en Wi-Fi)"
                failed.isNotEmpty() -> "À jour à $time, sauf : ${failed.joinToString()} (nouvel essai plus tard)"
                else -> "À jour à $time"
            }
            Result.success()
        } catch (e: Exception) {
            store.status = "Échec de la mise à jour : ${e.message ?: e.javaClass.simpleName}"
            store.log("Échec de la mise à jour : ${e.message ?: e.javaClass.simpleName}")
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    private fun isUnmetered(): Boolean {
        val cm = applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.activeNetwork != null && !cm.isActiveNetworkMetered
    }

    companion object {
        const val KEY_FORCE = "force"
        const val KEY_ONLY = "only"
        private const val LOW_SPACE_BYTES = 1_000_000_000L
        private const val MARGIN_BYTES = 100_000_000L
        private val LOCK = Mutex()
    }
}

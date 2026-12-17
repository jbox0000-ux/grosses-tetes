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
 * Tâche de fond : relit le flux, met à jour la liste et télécharge
 * l'émission à reprendre + la plus récente.
 */
class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = LOCK.withLock {
        withContext(Dispatchers.IO) { refresh() }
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
                // Toutes les intégrales du flux sont gardées pour le menu de choix ;
                // « Mes émissions » n'affiche que celles à partir de n-1.
                store.saveEpisodes((fresh + keptOld).sortedByDescending { it.pubDateMs })
                store.pruneHistory() // rien avant n-1
            }

            val force = inputData.getBoolean(KEY_FORCE, false)
            val allowDownload = force || isUnmetered()
            val failed = mutableListOf<String>()
            if (allowDownload) {
                store.cleanup() // libère d'abord la place (n-2 et avant)
                val start = System.currentTimeMillis()
                for (ep in store.downloadTargets()) {
                    if (isStopped) break
                    if (store.isDownloaded(ep.guid)) continue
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
                    } catch (e: Exception) {
                        store.setDownloading(null, 0)
                        failed += ep.displayTitle()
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
                !allowDownload -> "Liste à jour à $time (téléchargement en Wi-Fi)"
                failed.isNotEmpty() -> "À jour à $time, sauf : ${failed.joinToString()} (nouvel essai plus tard)"
                else -> "À jour à $time"
            }
            Result.success()
        } catch (e: Exception) {
            store.status = "Échec de la mise à jour : ${e.message ?: e.javaClass.simpleName}"
            if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    private fun isUnmetered(): Boolean {
        val cm = applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.activeNetwork != null && !cm.isActiveNetworkMetered
    }

    companion object {
        const val KEY_FORCE = "force"
        private val LOCK = Mutex()
    }
}

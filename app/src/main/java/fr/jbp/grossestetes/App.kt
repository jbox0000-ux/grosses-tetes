package fr.jbp.grossestetes

import android.app.Application
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        scheduleAutoRefresh(this)
    }

    companion object {
        /** Toutes les 2 heures, uniquement en Wi-Fi et batterie correcte. Survit aux redémarrages. */
        fun scheduleAutoRefresh(ctx: Context) {
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(2, TimeUnit.HOURS)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.UNMETERED)
                        .setRequiresBatteryNotLow(true)
                        .build()
                )
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(
                "auto-refresh", ExistingPeriodicWorkPolicy.KEEP, request
            )
        }

        /** force = true : télécharge aussi en 4G/5G (bouton « Actualiser »). */
        fun refreshNow(ctx: Context, force: Boolean) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setInputData(workDataOf(RefreshWorker.KEY_FORCE to force))
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "manual-refresh", ExistingWorkPolicy.APPEND_OR_REPLACE, request
            )
        }

        /** Mise à jour différée : sert à libérer le cache gardé pour le retour, après 10 min. */
        fun refreshLater(ctx: Context, delayMs: Long) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(RefreshWorker.KEY_FORCE to false))
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "return-expiry", ExistingWorkPolicy.REPLACE, request
            )
        }

        /**
         * Téléchargement prioritaire de l'émission que tu veux écouter maintenant,
         * sur n'importe quel réseau (4G comprise), sans attendre les autres.
         */
        fun downloadNow(ctx: Context, guid: String) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setInputData(workDataOf(RefreshWorker.KEY_ONLY to guid))
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "play-$guid", ExistingWorkPolicy.KEEP, request
            )
        }
    }
}

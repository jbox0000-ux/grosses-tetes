package fr.jbp.grossestetes

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Service de lecture : continue de jouer écran éteint, affiche les contrôles
 * dans la notification / l'écran verrouillé / la voiture, et enregistre la
 * position d'écoute toutes les 5 secondes.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())

    // Suivi continu : position écrite sur le disque toutes les 7 secondes pendant la lecture.
    private val saver = object : Runnable {
        override fun run() {
            savePosition()
            handler.postDelayed(this, 7_000)
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true
            )
            .setHandleAudioBecomingNoisy(true) // pause si on débranche le casque / coupe le Bluetooth
            .setSeekBackIncrementMs(30_000)
            .setSeekForwardIncrementMs(30_000)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                handler.removeCallbacks(saver)
                if (isPlaying) handler.post(saver) else savePosition()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.currentMediaItem?.mediaId?.let {
                        store.setFinished(it, true)
                        store.savePosition(it, 0L)
                    }
                    // Le cache glisse : on télécharge la suite et on supprime n-2.
                    App.refreshNow(this@PlaybackService, force = false)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                mediaItem?.mediaId?.takeIf { it.isNotEmpty() }?.let {
                    store.currentGuid = it
                    // Nouvelle émission en cours : le cache glisse autour d'elle.
                    App.refreshNow(this@PlaybackService, force = false)
                }
            }

            // Coupure réseau, fichier illisible… : on mémorise la position pour reprendre.
            override fun onPlayerError(error: PlaybackException) {
                savePosition()
            }
        })

        val openApp = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_FROM_NOTIFICATION, true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pending = PendingIntent.getActivity(
            this, 0, openApp, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        session = MediaSession.Builder(this, player)
            .setCallback(SessionCallback())
            .setSessionActivity(pending)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    private fun savePosition() {
        val p = session?.player ?: return
        val id = p.currentMediaItem?.mediaId ?: return
        if (id.isEmpty() || p.playbackState == Player.STATE_ENDED) return
        store.savePosition(id, p.currentPosition)
    }

    private fun buildItem(ep: Episode): MediaItem = MediaItem.Builder()
        .setMediaId(ep.guid)
        .setUri(store.uriFor(ep))
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(ep.displayTitle())
                .setArtist(getString(R.string.show_name))
                .build()
        )
        .build()

    private inner class SessionCallback : MediaSession.Callback {
        /** L'écran envoie juste l'identifiant de l'émission ; on retrouve ici le fichier ou l'adresse. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.mapNotNull { item ->
                store.episode(item.mediaId)?.let { buildItem(it) }
                    ?: item.takeIf { it.localConfiguration != null }
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        /** Reprise demandée par le système (bouton lecture du casque, carte média d'Android). */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val ep = store.resumeTarget()
                ?: return Futures.immediateFailedFuture(UnsupportedOperationException("rien à reprendre"))
            return Futures.immediateFuture(
                MediaSession.MediaItemsWithStartPosition(listOf(buildItem(ep)), 0, store.position(ep.guid))
            )
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        savePosition()
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        savePosition()
        handler.removeCallbacks(saver)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}

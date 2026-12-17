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
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.SilenceMediaSource
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Service de lecture : continue de jouer écran éteint, affiche les contrôles
 * dans la notification / l'écran verrouillé / la voiture, enregistre la position
 * d'écoute toutes les 7 secondes, gère le minuteur de sommeil et l'enchaînement.
 *
 * Enchaînement : derrière l'émission en cours, la liste de lecture contient
 * 10 secondes de silence puis l'émission suivante. Le lecteur ne s'arrête donc
 * jamais entre deux émissions, ce qui fonctionne aussi écran éteint.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())

    /** Dernière émission (et non le silence) passée dans le lecteur. */
    private var lastEpisodeId: String? = null

    // Suivi continu : position écrite sur le disque toutes les 7 secondes pendant la lecture.
    private val saver = object : Runnable {
        override fun run() {
            savePosition()
            handler.postDelayed(this, 7_000)
        }
    }

    // Minuteur de sommeil en minutes : vérifié chaque seconde pendant la lecture.
    private val sleepTick = object : Runnable {
        override fun run() {
            val end = store.sleepEnd
            if (end > 0 && System.currentTimeMillis() >= end) {
                store.sleepEnd = 0L
                player.pause()
            } else {
                handler.postDelayed(this, 1_000)
            }
        }
    }

    private val chainCheck = Runnable { ensureChain() }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)

        player = ExoPlayer.Builder(this)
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
                handler.removeCallbacks(sleepTick)
                if (isPlaying) {
                    handler.post(saver)
                    handler.post(sleepTick)
                } else {
                    savePosition()
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    // Fin de la liste : dernière émission disponible terminée.
                    player.currentMediaItem?.mediaId?.let { id ->
                        if (isEpisode(id)) store.markDone(id, true)
                    }
                    store.sleepEndOfEpisode = false
                    App.refreshNow(this@PlaybackService, force = false)
                }
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val id = mediaItem?.mediaId.orEmpty()
                val previous = lastEpisodeId
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO && previous != null && previous != id) {
                    // L'émission précédente est allée jusqu'au bout.
                    store.markDone(previous, true)
                    if (!isEpisode(id) && store.sleepEndOfEpisode) {
                        // Minuteur « fin de l'émission » : on s'arrête, la suivante attend en pause.
                        store.sleepEndOfEpisode = false
                        player.pause()
                        handler.post { if (player.hasNextMediaItem()) player.seekToNextMediaItem() }
                    }
                }
                if (isEpisode(id)) {
                    lastEpisodeId = id
                    store.currentGuid = id
                    // Nouvelle émission en cours : le cache glisse autour d'elle.
                    App.refreshNow(this@PlaybackService, force = false)
                }
                scheduleChainCheck()
            }

            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                scheduleChainCheck()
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

    private fun isEpisode(id: String?): Boolean = !id.isNullOrEmpty() && store.episode(id) != null

    private fun scheduleChainCheck() {
        handler.removeCallbacks(chainCheck)
        handler.post(chainCheck)
    }

    /**
     * Derrière l'émission en cours : 10 s de silence puis l'émission suivante.
     * Ne change rien si c'est déjà en place (appelée à chaque changement de liste).
     */
    private fun ensureChain() {
        if (player.mediaItemCount == 0) return
        val idx = player.currentMediaItemIndex
        val curId = player.currentMediaItem?.mediaId ?: return
        val ep = store.episode(curId) ?: return // pendant le silence, on ne touche à rien
        val next = store.nextAfter(ep)
        val count = player.mediaItemCount
        val ok = if (next == null) {
            count == idx + 1
        } else {
            count == idx + 3 &&
                !isEpisode(player.getMediaItemAt(idx + 1).mediaId) &&
                player.getMediaItemAt(idx + 2).mediaId == next.guid
        }
        if (ok) return
        if (count > idx + 1) player.removeMediaItems(idx + 1, count)
        if (next != null) {
            player.addMediaSource(SilenceMediaSource(CHAIN_PAUSE_US))
            player.addMediaItem(buildItem(next))
        }
    }

    private fun savePosition() {
        val id = player.currentMediaItem?.mediaId ?: return
        if (!isEpisode(id) || player.playbackState == Player.STATE_ENDED) return
        store.savePosition(id, player.currentPosition)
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
        if (!player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        savePosition()
        handler.removeCallbacks(saver)
        handler.removeCallbacks(sleepTick)
        handler.removeCallbacks(chainCheck)
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    companion object {
        /** Pause entre deux émissions : 10 secondes. */
        const val CHAIN_PAUSE_US = 10_000_000L
    }
}

package fr.jbp.grossestetes

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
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
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import java.io.ByteArrayOutputStream

/**
 * Service de lecture : continue de jouer écran éteint, affiche les contrôles
 * dans la notification / l'écran verrouillé / la voiture, enregistre la position
 * d'écoute toutes les 7 secondes, gère le minuteur de sommeil et l'enchaînement.
 *
 * Lecture uniquement depuis les fichiers téléchargés : jamais en ligne.
 *
 * Enchaînement : derrière l'émission en cours, la liste de lecture contient
 * 10 secondes de silence puis l'émission suivante (si elle est téléchargée).
 * Le lecteur ne s'arrête donc jamais entre deux émissions, même écran éteint.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private lateinit var store: Store
    private val handler = Handler(Looper.getMainLooper())

    /** Dernière émission (et non le silence) passée dans le lecteur. */
    private var lastEpisodeId: String? = null

    /** Image GT pour l'écran verrouillé, la notification et la voiture. */
    private val artwork: ByteArray? by lazy { renderArtwork() }

    // Toutes les 7 secondes pendant la lecture : position sur le disque, et
    // mise en place de l'enchaînement si l'émission suivante vient d'être téléchargée.
    private val saver = object : Runnable {
        override fun run() {
            savePosition()
            ensureChain()
            handler.postDelayed(this, 7_000)
        }
    }

    // Minuteur de sommeil en minutes : vérifié chaque seconde pendant la lecture.
    private val sleepTick = object : Runnable {
        override fun run() {
            val end = store.sleepEnd
            if (end > 0 && System.currentTimeMillis() >= end) {
                store.sleepEnd = 0L
                store.log("Minuteur : lecture arrêtée")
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
            .setWakeMode(C.WAKE_MODE_LOCAL)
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

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val id = player.currentMediaItem?.mediaId
                val title = id?.let { store.episode(it)?.displayTitle() } ?: return
                if (playWhenReady) {
                    store.log("Lecture : $title à ${formatClock(player.currentPosition)}")
                } else {
                    store.pausedAt = System.currentTimeMillis()
                    store.log("Pause : $title à ${formatClock(player.currentPosition)}")
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    // Fin de la liste : rien d'autre de prêt à enchaîner.
                    player.currentMediaItem?.mediaId?.let { id ->
                        val ep = store.episode(id)
                        if (ep != null) {
                            store.markDone(id, true)
                            store.log("Émission terminée : ${ep.displayTitle()}")
                            // La suivante n'était pas téléchargée : on la prépare tout de suite.
                            store.nextAfter(ep)?.let { App.downloadNow(this@PlaybackService, it.guid) }
                        }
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
                    store.log("Émission terminée : ${store.episode(previous)?.displayTitle() ?: previous}")
                    if (!isEpisode(id) && store.sleepEndOfEpisode) {
                        // Minuteur « fin de l'émission » : on s'arrête, la suivante attend en pause.
                        store.sleepEndOfEpisode = false
                        store.log("Minuteur : arrêt en fin d'émission")
                        player.pause()
                        handler.post { if (player.hasNextMediaItem()) player.seekToNextMediaItem() }
                    }
                }
                if (isEpisode(id)) {
                    if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                        store.log("Enchaînement : ${store.episode(id)?.displayTitle()}")
                    }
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

            // Fichier illisible… : on mémorise la position pour reprendre.
            override fun onPlayerError(error: PlaybackException) {
                savePosition()
                store.log("Erreur de lecture : ${error.errorCodeName}")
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
            .setCustomLayout(notificationButtons())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Boutons −30 s et +30 s dans la notification, l'écran verrouillé et la voiture. */
    private fun notificationButtons(): ImmutableList<CommandButton> = ImmutableList.of(
        CommandButton.Builder()
            .setDisplayName(getString(R.string.back))
            .setIconResId(R.drawable.ic_replay)
            .setPlayerCommand(Player.COMMAND_SEEK_BACK)
            .build(),
        CommandButton.Builder()
            .setDisplayName(getString(R.string.fwd))
            .setIconResId(R.drawable.ic_forward)
            .setPlayerCommand(Player.COMMAND_SEEK_FORWARD)
            .build(),
    )

    private fun isEpisode(id: String?): Boolean = !id.isNullOrEmpty() && store.episode(id) != null

    private fun scheduleChainCheck() {
        handler.removeCallbacks(chainCheck)
        handler.post(chainCheck)
    }

    /**
     * Derrière l'émission en cours : 10 s de silence puis l'émission suivante, si elle est
     * téléchargée. Ne change rien si c'est déjà en place.
     */
    private fun ensureChain() {
        if (player.mediaItemCount == 0) return
        val idx = player.currentMediaItemIndex
        val curId = player.currentMediaItem?.mediaId ?: return
        val ep = store.episode(curId) ?: return // pendant le silence, on ne touche à rien
        val next = store.nextAfter(ep)?.takeIf { store.isDownloaded(it.guid) }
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
        val nextItem = next?.let { buildItem(it) } ?: return
        player.addMediaSource(SilenceMediaSource(CHAIN_PAUSE_US))
        player.addMediaItem(nextItem)
    }

    private fun savePosition() {
        val id = player.currentMediaItem?.mediaId ?: return
        if (!isEpisode(id) || player.playbackState == Player.STATE_ENDED) return
        store.savePosition(id, player.currentPosition)
    }

    /** Élément de lecture d'une émission, ou null si son fichier n'est pas téléchargé. */
    private fun buildItem(ep: Episode): MediaItem? {
        val uri = store.uriFor(ep) ?: return null
        val meta = MediaMetadata.Builder()
            .setTitle(ep.displayTitle())
            .setArtist(ep.guests.ifEmpty { getString(R.string.show_name) })
            .setAlbumTitle(getString(R.string.show_name))
        artwork?.let { meta.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
        return MediaItem.Builder()
            .setMediaId(ep.guid)
            .setUri(uri)
            .setMediaMetadata(meta.build())
            .build()
    }

    private fun renderArtwork(): ByteArray? = try {
        val d = ContextCompat.getDrawable(this, R.drawable.ic_gt_art)!!
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, 512, 512)
        d.draw(Canvas(bmp))
        ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    } catch (e: Exception) {
        null
    }

    private inner class SessionCallback : MediaSession.Callback {

        /** La notification n'affiche ni « précédent » ni « suivant », mais −30 s et +30 s. */
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            if (session.isMediaNotificationController(controller)) {
                val commands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS)
                    .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                    .remove(Player.COMMAND_SEEK_TO_NEXT)
                    .remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    .build()
                return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                    .setAvailablePlayerCommands(commands)
                    .setCustomLayout(notificationButtons())
                    .build()
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
        }

        /** L'écran envoie juste l'identifiant de l'émission ; on retrouve ici son fichier. */
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> {
            val resolved = mediaItems.mapNotNull { item ->
                store.episode(item.mediaId)?.let { buildItem(it) }
            }.toMutableList()
            return Futures.immediateFuture(resolved)
        }

        /** Reprise demandée par le système (bouton lecture du casque, carte média d'Android). */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val ep = store.resumeTarget()
            val item = ep?.let { buildItem(it) }
                ?: return Futures.immediateFailedFuture(UnsupportedOperationException("rien à reprendre"))
            val saved = store.position(ep.guid)
            val start = (saved - store.resumeBackMs()).coerceAtLeast(0L)
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(listOf(item), 0, start))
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

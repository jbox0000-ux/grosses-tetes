package fr.jbp.grossestetes

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.view.WindowManager
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture

@OptIn(UnstableApi::class)
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var nowTitle: TextView
    private lateinit var timeText: TextView
    private lateinit var seek: SeekBar
    private lateinit var btnPlay: Button
    private lateinit var statusText: TextView
    private lateinit var adapter: EpisodeAdapter

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())

    private var loadAfterRefresh = false
    private var dragging = false
    private var tick = 0

    // Écran allumé pendant 5 minutes après l'ouverture ou le dernier appui.
    private val screenOff = Runnable {
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun keepScreenOn() {
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        handler.removeCallbacks(screenOff)
        handler.postDelayed(screenOff, 5 * 60_000L)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        keepScreenOn()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)

        nowTitle = findViewById(R.id.nowTitle)
        timeText = findViewById(R.id.time)
        seek = findViewById(R.id.seek)
        btnPlay = findViewById(R.id.btnPlay)
        statusText = findViewById(R.id.status)

        findViewById<Button>(R.id.btnBack).setOnClickListener { controller?.seekBack() }
        findViewById<Button>(R.id.btnFwd).setOnClickListener { controller?.seekForward() }
        btnPlay.setOnClickListener { togglePlay() }
        findViewById<Button>(R.id.btnRefresh).setOnClickListener {
            statusText.setText(R.string.refresh_requested)
            App.refreshNow(this, force = true)
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) timeText.text = "${formatClock(progress * 1000L)} / ${formatClock(sb.max * 1000L)}"
            }
            override fun onStartTrackingTouch(sb: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                dragging = false
                controller?.seekTo(sb.progress * 1000L)
            }
        })

        adapter = EpisodeAdapter()
        val list = findViewById<ListView>(R.id.list)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> onEpisodeClicked(adapter.items[position]) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onStart() {
        super.onStart()

        keepScreenOn()
        store.prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        refreshList()
        statusText.text = store.status

        if (System.currentTimeMillis() - store.lastRefresh > 2 * 3_600_000L) {
            App.refreshNow(this, force = false)
        }

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val c = try { future.get() } catch (e: Exception) { return@addListener }
            if (controllerFuture !== future) { c.release(); return@addListener }
            controller = c
            c.addListener(playerListener)
            refreshList()
            loadResumeTarget()
        }, ContextCompat.getMainExecutor(this))

        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        handler.removeCallbacks(screenOff)
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        store.prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onStop()
    }

    // ---------- Lecture ----------

    /**
     * À l'ouverture : prépare l'émission en cours à la bonne seconde, EN PAUSE.
     * Jamais de lecture automatique : c'est le bouton ▶ qui lance.
     */
    private fun loadResumeTarget() {
        val c = controller ?: return
        if (c.currentMediaItem != null && c.playbackState != Player.STATE_ENDED) return
        if (store.episodes().isEmpty()) {
            // Premier lancement : on attend la liste.
            loadAfterRefresh = true
            App.refreshNow(this, force = false)
            return
        }
        val ep = store.resumeTarget()
        if (ep == null) {
            Toast.makeText(this, R.string.nothing_new, Toast.LENGTH_LONG).show()
            return
        }
        prepareEpisode(ep, play = false)
    }

    private fun playEpisode(ep: Episode) = prepareEpisode(ep, play = true)

    private fun prepareEpisode(ep: Episode, play: Boolean) {
        val c = controller ?: return
        // On mémorise la position de l'émission qu'on quitte.
        c.currentMediaItem?.mediaId?.let { oldId ->
            if (oldId.isNotEmpty() && oldId != ep.guid && c.playbackState != Player.STATE_ENDED) {
                store.savePosition(oldId, c.currentPosition)
            }
        }
        if (store.isDone(ep)) {
            store.setFinished(ep.guid, false)
            store.savePosition(ep.guid, 0L)
        }
        store.currentGuid = ep.guid
        // Reprise avec 3 secondes de recul pour ne pas perdre le début de la phrase.
        val saved = store.position(ep.guid)
        val start = if (saved > 3_000) saved - 3_000 else 0L
        val item = MediaItem.Builder()
            .setMediaId(ep.guid)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(ep.shortTitle())
                    .setArtist(getString(R.string.show_name))
                    .build()
            )
            .build()
        c.setMediaItem(item, start)
        c.prepare()
        if (play) c.play()
        refreshList()
    }

    private fun togglePlay() {
        val c = controller ?: return
        when {
            isActuallyPlaying(c) -> c.pause()
            c.mediaItemCount == 0 || c.playbackState == Player.STATE_ENDED -> {
                val ep = store.resumeTarget() ?: store.episodes().firstOrNull() ?: return
                playEpisode(ep)
            }
            c.playbackState == Player.STATE_IDLE -> { c.prepare(); c.play() }
            else -> c.play()
        }
    }

    private fun onEpisodeClicked(ep: Episode) {
        val c = controller ?: return
        if (c.currentMediaItem?.mediaId == ep.guid && c.playbackState != Player.STATE_ENDED) {
            togglePlay()
        } else {
            playEpisode(ep)
        }
    }

    private fun isActuallyPlaying(c: Player): Boolean =
        c.playWhenReady &&
            (c.playbackState == Player.STATE_READY || c.playbackState == Player.STATE_BUFFERING)

    // ---------- Affichage ----------

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updatePlayerUi()
        }

        override fun onPlayerError(error: PlaybackException) {
            statusText.text = getString(R.string.play_error, error.localizedMessage ?: error.errorCodeName)
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Store.KEY_EPISODES, Store.KEY_FILES -> {
                refreshList()
                if (loadAfterRefresh && store.episodes().isNotEmpty()) {
                    loadAfterRefresh = false
                    loadResumeTarget()
                }
            }
            Store.KEY_STATUS -> statusText.text = store.status
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            updatePlayerUi()
            if (++tick % 5 == 0) adapter.notifyDataSetChanged()
            handler.postDelayed(this, 1_000)
        }
    }

    private fun refreshList() {
        adapter.items = store.episodes()
        adapter.notifyDataSetChanged()
        updatePlayerUi()
    }

    private fun updatePlayerUi() {
        val c = controller
        val loadedId = c?.currentMediaItem?.mediaId
        val ep = loadedId?.let { store.episode(it) } ?: store.resumeTarget()
        nowTitle.text = ep?.shortTitle() ?: getString(R.string.no_episode)

        if (c == null || c.currentMediaItem == null) {
            setTimes(ep?.let { store.position(it.guid) } ?: 0L, ep?.durationMs ?: 0L)
            btnPlay.setText(R.string.play)
            return
        }
        val duration = if (c.duration > 0) c.duration else ep?.durationMs ?: 0L
        setTimes(c.currentPosition, duration)
        btnPlay.setText(if (isActuallyPlaying(c)) R.string.pause else R.string.play)
    }

    private fun setTimes(position: Long, duration: Long) {
        seek.max = (duration / 1000).toInt().coerceAtLeast(1)
        if (!dragging) {
            seek.progress = (position / 1000).toInt()
            timeText.text = "${formatClock(position)} / ${formatClock(duration)}"
        }
    }

    private fun describe(ep: Episode): String {
        val pos = store.position(ep.guid)
        val listening = when {
            store.isDone(ep) -> "Écoutée"
            pos > 0 -> "Arrêtée à ${formatHuman(pos)} sur ${formatHuman(ep.durationMs)}"
            else -> "Pas encore écoutée · ${formatHuman(ep.durationMs)}"
        }
        val where = if (store.isDownloaded(ep.guid)) "sur le téléphone" else "en ligne"
        return "$listening · $where"
    }

    private inner class EpisodeAdapter : BaseAdapter() {
        var items: List<Episode> = emptyList()

        override fun getCount(): Int = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = convertView
                ?: layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
            val ep = items[position]
            val currentId = controller?.currentMediaItem?.mediaId ?: store.currentGuid
            val marker = if (ep.guid == currentId) "▶ " else ""
            v.findViewById<TextView>(android.R.id.text1).text = marker + ep.shortTitle()
            v.findViewById<TextView>(android.R.id.text2).text = describe(ep)
            return v
        }
    }

    companion object {
        const val EXTRA_FROM_NOTIFICATION = "from_notification"
    }
}

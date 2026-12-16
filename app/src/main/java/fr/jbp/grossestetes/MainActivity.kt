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
import android.widget.CheckBox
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

    private var pendingAutoPlay = false
    private var autoPlayAfterRefresh = false
    private var dragging = false
    private var tick = 0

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

        val auto = findViewById<CheckBox>(R.id.autoPlay)
        auto.isChecked = store.autoPlay
        auto.setOnCheckedChangeListener { _, checked -> store.autoPlay = checked }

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

        // Lecture automatique à chaque ouverture de l'appli (« OK Google, ouvre … »),
        // sauf après une simple rotation d'écran ou un appui sur la notification.
        val fromNotification = intent?.getBooleanExtra(EXTRA_FROM_NOTIFICATION, false) == true
        intent?.removeExtra(EXTRA_FROM_NOTIFICATION)
        pendingAutoPlay = store.autoPlay && !lastStopWasConfigChange && !fromNotification
        lastStopWasConfigChange = false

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
            if (pendingAutoPlay) {
                pendingAutoPlay = false
                autoResume()
            }
        }, ContextCompat.getMainExecutor(this))

        handler.post(ticker)
    }

    override fun onStop() {
        lastStopWasConfigChange = isChangingConfigurations
        handler.removeCallbacks(ticker)
        store.prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        controller?.removeListener(playerListener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        controller = null
        super.onStop()
    }

    // ---------- Lecture ----------

    /** Reprend l'émission en cours à la bonne seconde, ou lance la suivante. */
    private fun autoResume() {
        val c = controller ?: return
        if (isActuallyPlaying(c)) return
        if (store.episodes().isEmpty()) {
            // Premier lancement : on attend la liste puis on lance.
            autoPlayAfterRefresh = true
            App.refreshNow(this, force = false)
            return
        }
        val ep = store.resumeTarget()
        if (ep == null) {
            Toast.makeText(this, R.string.nothing_new, Toast.LENGTH_LONG).show()
            return
        }
        val state = c.playbackState
        if (c.currentMediaItem?.mediaId == ep.guid &&
            (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
        ) {
            c.play()
        } else {
            playEpisode(ep)
        }
    }

    private fun playEpisode(ep: Episode) {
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
        c.play()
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
                if (autoPlayAfterRefresh && store.episodes().isNotEmpty()) {
                    autoPlayAfterRefresh = false
                    autoResume()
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
        private var lastStopWasConfigChange = false
    }
}

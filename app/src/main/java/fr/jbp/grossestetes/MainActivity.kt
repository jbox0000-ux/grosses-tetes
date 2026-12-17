package fr.jbp.grossestetes

import android.app.Activity
import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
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
    private lateinit var label: TextView
    private lateinit var title: TextView
    private lateinit var meta: TextView
    private lateinit var wave: WaveformView
    private lateinit var seek: SeekBar
    private lateinit var tPos: TextView
    private lateinit var tDur: TextView
    private lateinit var btnPlay: ImageButton
    private lateinit var where: TextView
    private lateinit var statusText: TextView
    private lateinit var netText: TextView
    private lateinit var rows: LinearLayout
    private lateinit var cacheText: TextView

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())

    private var loadAfterRefresh = false
    private var dragging = false
    private var tick = 0
    private var lastPlaying = false

    // ---------- Écran allumé 5 minutes après l'ouverture ou le dernier appui ----------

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

    // ---------- Cycle de vie ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = Store(this)

        label = findViewById(R.id.label)
        title = findViewById(R.id.title)
        meta = findViewById(R.id.meta)
        wave = findViewById(R.id.wave)
        seek = findViewById(R.id.seek)
        tPos = findViewById(R.id.tPos)
        tDur = findViewById(R.id.tDur)
        btnPlay = findViewById(R.id.btnPlay)
        where = findViewById(R.id.where)
        statusText = findViewById(R.id.status)
        netText = findViewById(R.id.net)
        rows = findViewById(R.id.rows)
        cacheText = findViewById(R.id.cacheText)

        findViewById<View>(R.id.btnBack).setOnClickListener { controller?.seekBack() }
        findViewById<View>(R.id.btnFwd).setOnClickListener { controller?.seekForward() }
        btnPlay.setOnClickListener { togglePlay() }
        findViewById<View>(R.id.btnRefresh).setOnClickListener {
            statusText.setText(R.string.refresh_requested)
            App.refreshNow(this, force = true)
        }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showPicker() }
        findViewById<View>(R.id.btnPick).setOnClickListener { showPicker() }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) tPos.text = formatClock(progress * 1000L)
            }
            override fun onStartTrackingTouch(sb: SeekBar) { dragging = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                dragging = false
                controller?.seekTo(sb.progress * 1000L)
            }
        })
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
        updateNet()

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
            loadAfterRefresh = true // premier lancement : on attend la liste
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
                    .setTitle(ep.displayTitle())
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

    // ---------- Menu « Choisir l'émission en cours » ----------

    private fun showPicker() {
        val all = store.episodes() // toutes les intégrales disponibles, la plus récente en premier
        if (all.isEmpty()) {
            Toast.makeText(this, R.string.no_episode, Toast.LENGTH_SHORT).show()
            return
        }
        val dialog = Dialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_picker, null)
        view.findViewById<TextView>(R.id.sheetSub).text =
            "Toutes les intégrales disponibles : ${all.size}."
        val opts = view.findViewById<LinearLayout>(R.id.opts)
        val currentId = currentId()
        for (ep in all) {
            val row = layoutInflater.inflate(R.layout.item_option, opts, false)
            val pos = store.position(ep.guid)
            val state = when {
                store.isDone(ep) -> "Écoutée"
                pos > 0 -> "Arrêtée à ${formatHuman(pos)}"
                else -> "Pas encore écoutée"
            }
            row.findViewById<TextView>(R.id.title).text = ep.displayTitle()
            row.findViewById<TextView>(R.id.sub).text = "${formatHuman(ep.durationMs)} · $state"
            row.findViewById<ImageView>(R.id.dot).setImageResource(
                if (ep.guid == currentId) R.drawable.radio_on else R.drawable.radio_off
            )
            row.setOnClickListener {
                dialog.dismiss()
                chooseCurrent(ep)
            }
            opts.addView(row)
        }
        dialog.setContentView(view)
        dialog.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.attributes = w.attributes.apply { windowAnimations = android.R.style.Animation_InputMethod }
        }
        // Hauteur limitée à 78 % de l'écran ; la liste défile au-delà.
        val maxH = (resources.displayMetrics.heightPixels * 0.78f).toInt()
        view.measure(
            View.MeasureSpec.makeMeasureSpec(resources.displayMetrics.widthPixels, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        if (view.measuredHeight > maxH) {
            val scroll = view.findViewById<View>(R.id.optsScroll)
            scroll.layoutParams = scroll.layoutParams.apply {
                height = maxH - (view.measuredHeight - scroll.measuredHeight)
            }
        }
        dialog.show()
    }

    private fun chooseCurrent(ep: Episode) {
        if (ep.guid == currentId()) return
        // On garde la position de l'émission qu'on quitte avant de changer.
        controller?.let { c ->
            c.currentMediaItem?.mediaId?.let { oldId ->
                if (oldId.isNotEmpty() && c.playbackState != Player.STATE_ENDED) {
                    store.savePosition(oldId, c.currentPosition)
                }
            }
        }
        store.chooseCurrent(ep.guid)
        if (controller != null) prepareEpisode(ep, play = false) else refreshList()
        App.refreshNow(this, force = false) // le cache se recale autour d'elle
        Toast.makeText(this, "${ep.displayTitle()} devient l'émission en cours", Toast.LENGTH_SHORT).show()
    }

    // ---------- Affichage ----------

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updatePlayerUi()
            val playing = isActuallyPlaying(player)
            if (playing != lastPlaying) {
                lastPlaying = playing
                refreshList()
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            statusText.text = getString(R.string.play_error, error.localizedMessage ?: error.errorCodeName)
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            Store.KEY_EPISODES, Store.KEY_FILES, Store.KEY_DL -> {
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
            if (++tick % 5 == 0) {
                refreshList()
                updateNet()
            }
            handler.postDelayed(this, 1_000)
        }
    }

    private fun currentId(): String? = controller?.currentMediaItem?.mediaId ?: store.currentGuid

    private fun updateNet() {
        val cm: ConnectivityManager? = getSystemService(ConnectivityManager::class.java)
        netText.text = if (cm == null || cm.activeNetwork == null) "Hors ligne"
        else if (cm.isActiveNetworkMetered) "Données mobiles"
        else "Wi-Fi"
    }

    private fun updatePlayerUi() {
        val c = controller
        val loaded = c?.currentMediaItem?.mediaId?.let { store.episode(it) }
        val ep = loaded ?: store.resumeTarget()
        val playing = c != null && isActuallyPlaying(c)

        label.setText(if (playing) R.string.label_playing else R.string.label_paused)
        title.text = ep?.displayTitle() ?: getString(R.string.no_episode)

        val duration = when {
            c != null && loaded != null && c.duration > 0 -> c.duration
            else -> ep?.durationMs ?: 0L
        }
        val position = if (c != null && loaded != null) c.currentPosition
        else ep?.let { store.position(it.guid) } ?: 0L

        val mb = when {
            ep == null -> 0L
            store.isDownloaded(ep.guid) -> store.file(ep.guid).length() / 1_000_000
            else -> ep.sizeBytes / 1_000_000
        }
        meta.text = if (ep == null) "" else
            "L'intégrale · ${formatHuman(duration)}" + (if (mb > 0) " · $mb Mo" else "")

        seek.max = (duration / 1000).toInt().coerceAtLeast(1)
        if (!dragging) {
            seek.progress = (position / 1000).toInt()
            tPos.text = formatClock(position)
        }
        tDur.text = formatClock(duration)
        wave.progress = if (duration > 0) position.toFloat() / duration else 0f

        btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnPlay.contentDescription = getString(if (playing) R.string.pause else R.string.play)

        where.text = if (ep == null) "" else
            (if (store.isDownloaded(ep.guid)) "Sur le téléphone" else "En ligne") +
                " · position sauvée toutes les 7 s"
    }

    private fun refreshList() {
        val chrono = store.episodes().sortedBy { it.pubDateMs }
        val curId = currentId()
        val ci = chrono.indexOfFirst { it.guid == curId }
        val dl = store.downloading()
        val c = controller
        val playing = c != null && isActuallyPlaying(c)

        rows.removeAllViews()
        for (ep in store.visibleEpisodes()) {
            val v = layoutInflater.inflate(R.layout.item_episode, rows, false)
            val isCur = ep.guid == curId

            v.findViewById<TextView>(R.id.title).text = ep.displayTitle()
            v.findViewById<View>(R.id.bars).visibility = if (isCur && playing) View.VISIBLE else View.GONE

            // Étiquette : en cours, n-1, n+1, n+2, n+3
            val chip = v.findViewById<TextView>(R.id.chip)
            val k = if (ci >= 0) chrono.indexOf(ep) - ci else Int.MIN_VALUE
            val role = when {
                k == 0 -> "en cours"
                k == -1 -> "n-1"
                k in 1..3 -> "n+$k"
                else -> null
            }
            if (role == null) {
                chip.visibility = View.GONE
            } else {
                chip.visibility = View.VISIBLE
                chip.text = role
                if (k == 0) {
                    chip.setBackgroundResource(R.drawable.chip_filled)
                    chip.setTextColor(Color.WHITE)
                } else {
                    chip.setBackgroundResource(R.drawable.chip_outline)
                    chip.setTextColor(getColor(R.color.ink))
                }
            }

            v.findViewById<TextView>(R.id.sub).text = describe(ep, isCur, playing)

            // État du fichier : téléchargement, sur le téléphone, en ligne
            val icon = v.findViewById<ImageView>(R.id.stIcon)
            val text = v.findViewById<TextView>(R.id.stText)
            val prog = v.findViewById<ProgressBar>(R.id.stProg)
            val color: Int
            when {
                dl != null && dl.first == ep.guid -> {
                    icon.setImageResource(R.drawable.ic_download)
                    text.text = "${dl.second} %"
                    prog.visibility = View.VISIBLE
                    prog.progress = dl.second
                    color = getColor(R.color.soft)
                }
                store.isDownloaded(ep.guid) -> {
                    icon.setImageResource(R.drawable.ic_phone_check)
                    text.text = "Sur le\ntéléphone"
                    prog.visibility = View.GONE
                    color = getColor(R.color.ok)
                }
                else -> {
                    icon.setImageResource(R.drawable.ic_cloud)
                    text.text = "En ligne"
                    prog.visibility = View.GONE
                    color = getColor(R.color.soft)
                }
            }
            icon.imageTintList = ColorStateList.valueOf(color)
            text.setTextColor(color)

            if (isCur) v.setBackgroundColor(getColor(R.color.tint))
            v.setOnClickListener { onEpisodeClicked(ep) }
            rows.addView(v)
        }

        val n = store.fileCount()
        cacheText.text = "Sur le téléphone : $n émissions · ${store.cacheMb()} Mo " +
            "(la précédente, celle en cours et les 3 suivantes)"
        updatePlayerUi()
    }

    private fun describe(ep: Episode, isCur: Boolean, playing: Boolean): String {
        val c = controller
        if (isCur) {
            val pos = if (c != null && c.currentMediaItem?.mediaId == ep.guid) c.currentPosition
            else store.position(ep.guid)
            val verb = if (playing) "En écoute" else "Arrêtée"
            return "$verb à ${formatClock(pos)} sur ${formatHuman(ep.durationMs)}"
        }
        val pos = store.position(ep.guid)
        return when {
            store.isDone(ep) -> "Écoutée"
            pos > 0 -> "Arrêtée à ${formatHuman(pos)} sur ${formatHuman(ep.durationMs)}"
            else -> "Pas encore écoutée · ${formatHuman(ep.durationMs)}"
        }
    }

    companion object {
        const val EXTRA_FROM_NOTIFICATION = "from_notification"
    }
}

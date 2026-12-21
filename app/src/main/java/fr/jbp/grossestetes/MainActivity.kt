package fr.jbp.grossestetes

import android.app.Activity
import android.app.Dialog
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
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
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(UnstableApi::class)
class MainActivity : Activity() {

    private lateinit var store: Store
    private lateinit var title: TextView
    private lateinit var meta: TextView
    private lateinit var guests: TextView
    private lateinit var seek: SeekBar
    private lateinit var tPos: TextView
    private lateinit var tDur: TextView
    private lateinit var tEnd: TextView
    private lateinit var verText: TextView
    private lateinit var btnPlay: ImageButton
    private lateinit var btnSleep: ImageButton
    private var sleepBgDefault: Drawable? = null
    private lateinit var sleepLine: TextView
    private lateinit var statusText: TextView
    private lateinit var netText: TextView
    private lateinit var rows: LinearLayout
    private lateinit var cacheText: TextView
    private lateinit var nextBar: View
    private lateinit var nextText: TextView
    private lateinit var playRing: android.widget.ProgressBar
    private lateinit var playPct: TextView
    private lateinit var waitLine: TextView
    private lateinit var updBar: View
    private lateinit var updText: TextView
    private lateinit var retBar: View
    private lateinit var retHold: View
    private lateinit var retText: TextView
    private lateinit var retLeft: TextView

    /** Émission demandée mais pas encore téléchargée : la lecture démarre dès que le fichier est prêt. */
    private var waitingGuid: String? = null
    private var dragFrom: Long = -1L
    private var updating = false
    private var checking = false

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())

    private var loadAfterRefresh = false
    private var dragging = false
    private var holding = false
    private var listDirty = false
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

        title = findViewById(R.id.title)
        meta = findViewById(R.id.meta)
        guests = findViewById(R.id.guests)
        seek = findViewById(R.id.seek)
        tPos = findViewById(R.id.tPos)
        tDur = findViewById(R.id.tDur)
        tEnd = findViewById(R.id.tEnd)
        btnPlay = findViewById(R.id.btnPlay)
        btnSleep = findViewById(R.id.btnSleep)
        sleepBgDefault = btnSleep.background
        sleepLine = findViewById(R.id.sleepLine)
        statusText = findViewById(R.id.status)
        netText = findViewById(R.id.net)
        rows = findViewById(R.id.rows)
        cacheText = findViewById(R.id.cacheText)
        verText = findViewById(R.id.verText)
        verText.text = versionLabel()
        verText.setOnClickListener { checkNow { verText.text = it } }
        nextBar = findViewById(R.id.nextBar)
        nextText = findViewById(R.id.nextText)
        playRing = findViewById(R.id.playRing)
        playPct = findViewById(R.id.playPct)
        waitLine = findViewById(R.id.waitLine)
        updBar = findViewById(R.id.updBar)
        updText = findViewById(R.id.updText)
        retBar = findViewById(R.id.retBar)
        retHold = findViewById(R.id.retHold)
        retText = findViewById(R.id.retText)
        retLeft = findViewById(R.id.retLeft)

        findViewById<View>(R.id.logo).setOnLongClickListener { showJournal(); true }
        findViewById<View>(R.id.updGo).setOnClickListener { installUpdate() }
        attachReturnTouch()

        findViewById<View>(R.id.btnBack).setOnClickListener { controller?.seekBack() }
        findViewById<View>(R.id.btnFwd).setOnClickListener { controller?.seekForward() }
        btnPlay.setOnClickListener { togglePlay() }
        findViewById<View>(R.id.btnRefresh).setOnClickListener {
            statusText.setText(R.string.refresh_requested)
            App.refreshNow(this, force = true)
        }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showPicker() }
        btnSleep.setOnClickListener { showSleep() }
        findViewById<View>(R.id.nextCancel).setOnClickListener { cancelChain() }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) tPos.text = formatClock(progress * 1000L)
            }
            override fun onStartTrackingTouch(sb: SeekBar) {
                dragging = true
                val c = controller
                dragFrom = if (c != null && c.currentMediaItem?.mediaId?.let { store.episode(it) } != null)
                    c.currentPosition else -1L
            }
            override fun onStopTrackingTouch(sb: SeekBar) {
                dragging = false
                val c = controller ?: return
                val to = sb.progress * 1000L
                val id = c.currentMediaItem?.mediaId
                // Saut de plus de 5 minutes : on propose de revenir à l'endroit quitté.
                if (dragFrom >= 0 && id != null && kotlin.math.abs(to - dragFrom) > BIG_JUMP_MS) {
                    offerReturn(id, dragFrom)
                }
                dragFrom = -1L
                c.seekTo(to)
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
        updateSleepUi()
        updateReturnUi()
        updateUpdUi()
        if (System.currentTimeMillis() - store.updateCheckedAt > 6 * 3_600_000L) {
            Thread {
                Updater.check(applicationContext)
                runOnUiThread { updateUpdUi() }
            }.start()
        }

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

    private fun playEpisode(ep: Episode, offer: Boolean = false) = prepareEpisode(ep, play = true, offer = offer)

    /**
     * Charge une émission dans le lecteur.
     * offer = true : changement volontaire d'émission, on propose le retour pendant 10 min.
     * startAt : position exacte (retour) ; sinon position enregistrée moins le recul (3 s ou 15 s).
     * Jamais de lecture en ligne : si le fichier n'est pas là, on le télécharge en priorité
     * et la lecture démarre dès qu'il est prêt.
     */
    private fun prepareEpisode(ep: Episode, play: Boolean, offer: Boolean = false, startAt: Long? = null) {
        val c = controller ?: return
        // On mémorise la position de l'émission qu'on quitte (si elle n'est pas finie).
        val oldId = c.currentMediaItem?.mediaId?.takeIf { store.episode(it) != null } ?: store.currentGuid
        if (oldId != null && oldId != ep.guid) {
            val oldPos = if (c.currentMediaItem?.mediaId == oldId) c.currentPosition else store.position(oldId)
            if (!store.isFinished(oldId) && c.playbackState != Player.STATE_ENDED &&
                c.currentMediaItem?.mediaId == oldId
            ) {
                store.savePosition(oldId, oldPos)
            }
            if (offer && !store.isFinished(oldId)) offerReturn(oldId, oldPos)
        }
        if (store.isDone(ep)) store.markDone(ep.guid, false)
        store.currentGuid = ep.guid
        if (startAt != null) store.savePosition(ep.guid, startAt)

        if (!store.isDownloaded(ep.guid)) {
            // Pas encore sur le téléphone : on vide le lecteur et on attend le fichier.
            c.pause()
            c.clearMediaItems()
            if (play) {
                waitingGuid = ep.guid
                store.log("En attente du téléchargement : ${ep.displayTitle()}")
            }
            App.downloadNow(this, ep.guid)
            refreshList()
            return
        }
        waitingGuid = null
        val saved = store.position(ep.guid)
        val start = startAt ?: (saved - store.resumeBackMs()).coerceAtLeast(0L)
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
        if (waitingGuid != null) {
            waitingGuid = null
            Toast.makeText(this, "Lecture annulée, le téléchargement continue", Toast.LENGTH_SHORT).show()
            updatePlayerUi()
            return
        }
        when {
            isActuallyPlaying(c) -> c.pause()
            c.mediaItemCount == 0 || c.playbackState == Player.STATE_ENDED -> {
                val ep = store.currentGuid?.let { store.episode(it) }?.takeIf { !store.isDone(it) }
                    ?: store.resumeTarget() ?: store.episodes().firstOrNull() ?: return
                playEpisode(ep)
            }
            c.playbackState == Player.STATE_IDLE -> { c.prepare(); c.play() }
            else -> {
                // Reprise : recul de 3 s, ou 15 s après plus d'une heure de pause.
                if (c.currentMediaItem?.mediaId?.let { store.episode(it) } != null) {
                    c.seekTo((c.currentPosition - store.resumeBackMs()).coerceAtLeast(0L))
                }
                c.play()
            }
        }
    }

    private fun onEpisodeClicked(ep: Episode) {
        val c = controller ?: return
        if (c.currentMediaItem?.mediaId == ep.guid && c.playbackState != Player.STATE_ENDED) {
            togglePlay()
        } else {
            playEpisode(ep, offer = true)
        }
    }

    private fun isActuallyPlaying(c: Player): Boolean =
        c.playWhenReady &&
            (c.playbackState == Player.STATE_READY || c.playbackState == Player.STATE_BUFFERING)

    /** Le lecteur est dans les 10 s de silence entre deux émissions. */
    private fun inChainPause(c: Player): Boolean {
        val id = c.currentMediaItem?.mediaId ?: return false
        return store.episode(id) == null && c.hasNextMediaItem()
    }

    /** Bouton « Annuler » du bandeau : la suivante attend en pause. */
    private fun cancelChain() {
        val c = controller ?: return
        c.pause()
        if (inChainPause(c)) c.seekToNextMediaItem()
        nextBar.visibility = View.GONE
        Toast.makeText(this, "Enchaînement annulé : la suivante est prête, touche ▶", Toast.LENGTH_SHORT).show()
    }

    // ---------- Appui long de 5 s : marquer comme écoutée ----------

    private fun markDone(ep: Episode) {
        if (store.isDone(ep)) {
            store.markDone(ep.guid, false)
            store.log("Marquée non écoutée : ${ep.displayTitle()}")
            Toast.makeText(this, "${ep.displayTitle()} : marquée non écoutée", Toast.LENGTH_SHORT).show()
            refreshList()
            return
        }
        val isCurrent = ep.guid == currentId()
        if (isCurrent) controller?.pause()
        store.markDone(ep.guid, true)
        store.log("Marquée écoutée : ${ep.displayTitle()}")
        if (isCurrent) {
            // L'émission en cours est finie : la suivante devient l'émission en cours, en pause.
            store.nextAfter(ep)?.let { prepareEpisode(it, play = false) }
        }
        App.refreshNow(this, force = false) // le cache glisse
        Toast.makeText(this, "${ep.displayTitle()} : marquée comme écoutée", Toast.LENGTH_SHORT).show()
        refreshList()
    }

    private fun attachTouch(row: View, ep: Episode) {
        val hold = row.findViewById<View>(R.id.hold)
        var fired = false
        val action = Runnable {
            fired = true
            holding = false
            hold.animate().cancel()
            hold.scaleX = 0f
            markDone(ep)
        }
        row.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    fired = false
                    holding = true
                    hold.scaleX = 0f
                    hold.animate().scaleX(1f).setDuration(LONG_PRESS_MS)
                        .setInterpolator(LinearInterpolator()).start()
                    handler.postDelayed(action, LONG_PRESS_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(action)
                    hold.animate().cancel()
                    hold.scaleX = 0f
                    holding = false
                    if (listDirty) handler.post { refreshList() }
                }
            }
            false // laisse passer le clic normal
        }
        row.setOnClickListener {
            if (fired) fired = false else onEpisodeClicked(ep)
        }
    }

    // ---------- Feuilles du bas : menu des émissions et minuteur ----------

    private fun openSheet(title: String, sub: String, fill: (LinearLayout, Dialog) -> Unit) {
        val dialog = Dialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_picker, null)
        view.findViewById<TextView>(R.id.sheetTitle).text = title
        view.findViewById<TextView>(R.id.sheetSub).text = sub
        fill(view.findViewById(R.id.opts), dialog)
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

    private fun addOption(
        opts: LinearLayout, text: String, sub: String?, extra: String?, selected: Boolean, onPick: () -> Unit,
    ) {
        val row = layoutInflater.inflate(R.layout.item_option, opts, false)
        row.findViewById<TextView>(R.id.title).text = text
        row.findViewById<TextView>(R.id.sub).apply {
            if (sub.isNullOrEmpty()) visibility = View.GONE else this.text = sub
        }
        row.findViewById<TextView>(R.id.guests).apply {
            if (extra.isNullOrEmpty()) visibility = View.GONE else this.text = extra
        }
        row.findViewById<ImageView>(R.id.dot)
            .setImageResource(if (selected) R.drawable.radio_on else R.drawable.radio_off)
        row.setOnClickListener { onPick() }
        opts.addView(row)
    }

    private fun showPicker() {
        val all = store.episodes() // toutes les intégrales disponibles, la plus récente en premier
        if (all.isEmpty()) {
            Toast.makeText(this, R.string.no_episode, Toast.LENGTH_SHORT).show()
            return
        }
        val currentId = currentId()
        openSheet(getString(R.string.pick), "Toutes les intégrales disponibles : ${all.size}.") { opts, dialog ->
            val ver = TextView(this).apply {
                text = versionLabel()
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.soft))
                textSize = 13f
                setPadding(0, dp(14), 0, dp(10))
                setOnClickListener {
                    checkNow { msg ->
                        text = msg
                    }
                }
            }
            opts.addView(ver)
            for (ep in all) {
                val pos = store.position(ep.guid)
                val state = when {
                    store.isDone(ep) -> "Écoutée"
                    pos > 0 -> "Arrêtée à ${formatHuman(pos)}"
                    else -> "Pas encore écoutée"
                }
                addOption(opts, ep.displayTitle(), "${formatHuman(ep.durationMs)} · $state", ep.guests,
                    ep.guid == currentId) {
                    dialog.dismiss()
                    chooseCurrent(ep)
                }
            }
        }
    }

    private fun chooseCurrent(ep: Episode) {
        if (ep.guid == currentId()) return
        controller?.let { c ->
            c.currentMediaItem?.mediaId?.let { oldId ->
                if (store.episode(oldId) != null && !store.isFinished(oldId) &&
                    c.playbackState != Player.STATE_ENDED
                ) {
                    store.savePosition(oldId, c.currentPosition)
                }
            }
        }
        val oldId = currentId()
        val oldPos = controller?.takeIf { it.currentMediaItem?.mediaId == oldId }?.currentPosition
            ?: oldId?.let { store.position(it) } ?: 0L
        if (oldId != null && store.episode(oldId) != null && !store.isFinished(oldId)) offerReturn(oldId, oldPos)
        store.chooseCurrent(ep.guid)
        store.log("Émission en cours choisie : ${ep.displayTitle()}")
        if (controller != null) prepareEpisode(ep, play = false) else refreshList()
        App.refreshNow(this, force = false) // le cache se recale autour d'elle
        Toast.makeText(this, "${ep.displayTitle()} devient l'émission en cours", Toast.LENGTH_SHORT).show()
    }

    private fun showSleep() {
        val eoe = store.sleepEndOfEpisode
        val timed = store.sleepEnd > System.currentTimeMillis()
        openSheet(getString(R.string.sleep), getString(R.string.sleep_sub)) { opts, dialog ->
            addOption(opts, "Désactivé", null, null, !eoe && !timed) {
                dialog.dismiss(); setSleep(0, false)
            }
            for (min in listOf(15, 30, 60)) {
                addOption(opts, "$min minutes", null, null, false) {
                    dialog.dismiss(); setSleep(min, false)
                }
            }
            addOption(opts, "Fin de l'émission", null, null, eoe) {
                dialog.dismiss(); setSleep(0, true)
            }
        }
    }

    private fun setSleep(minutes: Int, endOfEpisode: Boolean) {
        store.sleepEnd = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0L
        store.sleepEndOfEpisode = endOfEpisode
        updateSleepUi()
        val msg = sleepLabel() ?: "Minuteur désactivé"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun sleepLabel(): String? {
        if (store.sleepEndOfEpisode) return "Minuteur : arrêt à la fin de l'émission"
        val left = store.sleepEnd - System.currentTimeMillis()
        if (left <= 0) return null
        return "Minuteur : arrêt dans ${(left + 59_999) / 60_000} min"
    }

    private fun updateSleepUi() {
        val label = sleepLabel()
        if (label == null) {
            sleepLine.visibility = View.GONE
            btnSleep.background = sleepBgDefault
        } else {
            sleepLine.visibility = View.VISIBLE
            sleepLine.text = label
            btnSleep.setBackgroundResource(R.drawable.sleep_on_bg)
        }
    }

    // ---------- Retour à l'endroit quitté (10 minutes) ----------

    private fun offerReturn(guid: String, positionMs: Long) {
        store.offerReturn(guid, positionMs)
        App.refreshLater(this, Store.RETURN_MS + 5_000L) // libère le cache gardé à l'expiration
        updateReturnUi()
    }

    private fun updateReturnUi() {
        val r = store.returnOffer()
        val ep = r?.let { store.episode(it.guid) }
        if (r == null || ep == null) {
            retBar.visibility = View.GONE
            return
        }
        retText.text = "↩ Revenir à ${ep.displayTitle()} · ${formatClock(r.positionMs)}"
        retLeft.text = "${((r.untilMs - System.currentTimeMillis()) + 59_999) / 60_000} min"
        retBar.visibility = View.VISIBLE
    }

    private fun goBack() {
        val r = store.returnOffer() ?: return
        val ep = store.episode(r.guid) ?: return
        val c = controller ?: return
        val wasPlaying = isActuallyPlaying(c)
        store.clearReturn()
        store.log("Retour à ${ep.displayTitle()} · ${formatClock(r.positionMs)}")
        if (c.currentMediaItem?.mediaId == ep.guid) {
            c.seekTo(r.positionMs) // même émission : on revient juste à la seconde quittée
        } else {
            store.chooseCurrent(ep.guid)
            prepareEpisode(ep, play = wasPlaying, offer = false, startAt = r.positionMs)
        }
        App.refreshNow(this, force = false) // le cache se recale
        updateReturnUi()
        Toast.makeText(this, "Retour à ${ep.displayTitle()} · ${formatClock(r.positionMs)}", Toast.LENGTH_SHORT).show()
    }

    /** Appui court : retour. Appui maintenu 5 s : on ferme le bandeau (et on libère le cache). */
    private fun attachReturnTouch() {
        var fired = false
        val action = Runnable {
            fired = true
            retHold.animate().cancel()
            retHold.scaleX = 0f
            store.clearReturn()
            store.log("Retour abandonné")
            App.refreshNow(this, force = false)
            updateReturnUi()
            Toast.makeText(this, "Bandeau de retour fermé", Toast.LENGTH_SHORT).show()
        }
        retBar.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    fired = false
                    retHold.scaleX = 0f
                    retHold.animate().scaleX(1f).setDuration(LONG_PRESS_MS)
                        .setInterpolator(LinearInterpolator()).start()
                    handler.postDelayed(action, LONG_PRESS_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(action)
                    retHold.animate().cancel()
                    retHold.scaleX = 0f
                }
            }
            false
        }
        retBar.setOnClickListener { if (fired) fired = false else goBack() }
    }

    // ---------- Journal (appui long sur l'icône GT) ----------

    private fun showJournal() {
        val lines = store.journal()
        openSheet(getString(R.string.journal), getString(R.string.journal_sub)) { opts, _ ->
            val pad = (resources.displayMetrics.density * 20).toInt()
            val padV = (resources.displayMetrics.density * 8).toInt()
            for (line in lines.ifEmpty { listOf("Aucun événement") }) {
                val tv = TextView(this)
                tv.text = line
                tv.textSize = 14f
                tv.setTextColor(getColor(R.color.ink))
                tv.setPadding(pad, padV, pad, padV)
                opts.addView(tv)
            }
        }
    }

    // ---------- Nouvelle version ----------

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun versionLabel(): String =
        "Grosses Têtes v${Updater.installedName(this)} · touche pour chercher une mise à jour"

    /** Vérifie tout de suite s'il existe une version plus récente et le dit clairement. */
    private fun checkNow(say: (String) -> Unit) {
        if (checking || updating) return
        checking = true
        say("Vérification en cours…")
        Thread {
            val result = Updater.check(applicationContext)
            runOnUiThread {
                checking = false
                updateUpdUi()
                val msg = when (result) {
                    Updater.Result.UPDATE ->
                        "Nouvelle version ${store.updateName} disponible : touche « Installer » en haut de la liste"
                    Updater.Result.UP_TO_DATE ->
                        "✓ Pas de nouvelle version : tu as la dernière (v${Updater.installedName(this)})"
                    Updater.Result.ERROR ->
                        "Vérification impossible (pas de réseau ?). Réessaie plus tard."
                }
                say(msg)
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun updateUpdUi() {
        if (updating) return
        val code = store.updateCode
        if (code > Updater.installedCode(this) && store.updateUrl.isNotEmpty()) {
            updText.text = "Nouvelle version ${store.updateName} disponible"
            updBar.visibility = View.VISIBLE
        } else {
            updBar.visibility = View.GONE
        }
    }

    private fun installUpdate() {
        if (updating) return
        if (!Updater.ensurePermission(this)) {
            Toast.makeText(
                this, "Autorise l'installation pour Grosses Têtes, puis retouche « Installer »",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        val url = store.updateUrl
        if (url.isEmpty()) return
        updating = true
        updText.text = "Téléchargement de la mise à jour…"
        Thread {
            try {
                var last = -1
                val apk = Updater.download(applicationContext, url) { pct ->
                    if (pct != last) {
                        last = pct
                        runOnUiThread { updText.text = "Téléchargement de la mise à jour… $pct %" }
                    }
                }
                store.log("Mise à jour ${store.updateName} téléchargée")
                runOnUiThread {
                    updating = false
                    updText.text = "Nouvelle version ${store.updateName} prête"
                    Updater.install(this, apk)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    updating = false
                    updateUpdUi()
                    Toast.makeText(this, "Échec du téléchargement de la mise à jour", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    // ---------- Affichage ----------

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            updatePlayerUi()
            val playing = isActuallyPlaying(player)
            if (playing != lastPlaying || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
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
                val w = waitingGuid
                if (w != null && store.isDownloaded(w)) {
                    // Le fichier attendu est prêt : la lecture démarre.
                    waitingGuid = null
                    store.episode(w)?.let { prepareEpisode(it, play = true) }
                }
                refreshList()
                if (loadAfterRefresh && store.episodes().isNotEmpty()) {
                    loadAfterRefresh = false
                    loadResumeTarget()
                }
            }
            Store.KEY_STATUS -> statusText.text = store.status
            Store.KEY_SLEEP_END, Store.KEY_SLEEP_EOE -> updateSleepUi()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            updatePlayerUi()
            updateSleepUi()
            updateReturnUi()
            if (++tick % 5 == 0) {
                refreshList()
                updateNet()
            }
            handler.postDelayed(this, 1_000)
        }
    }

    /** L'émission en cours : celle du lecteur, ou pendant la pause de 10 s, celle qui suit. */
    private fun currentId(): String? {
        val id = controller?.currentMediaItem?.mediaId
        if (id != null && store.episode(id) != null) return id
        if (id != null) store.resumeTarget()?.let { return it.guid }
        return store.currentGuid
    }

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
        if (ep == null || ep.guests.isEmpty()) {
            guests.visibility = View.GONE
        } else {
            guests.visibility = View.VISIBLE
            guests.text = ep.guests
        }

        seek.max = (duration / 1000).toInt().coerceAtLeast(1)
        if (!dragging) {
            seek.progress = (position / 1000).toInt()
            tPos.text = formatClock(position)
        }
        tDur.text = formatClock(duration)
        if (duration > 0 && ep != null && !store.isDone(ep)) {
            val remaining = (duration - position).coerceAtLeast(0L)
            val end = java.time.LocalTime.now().plusSeconds(remaining / 1000)
            tEnd.text = "fini vers " + String.format(java.util.Locale.FRANCE, "%dh%02d", end.hour, end.minute)
            tEnd.visibility = View.VISIBLE
        } else {
            tEnd.visibility = View.GONE
        }

        val w = waitingGuid
        if (w != null) {
            val dl = store.downloading()
            val pct = if (dl != null && dl.first == w) dl.second else 0
            btnPlay.setImageDrawable(null)
            btnPlay.contentDescription = "Téléchargement $pct %"
            playRing.visibility = View.VISIBLE
            playRing.progress = pct
            playPct.visibility = View.VISIBLE
            playPct.text = "$pct %"
            waitLine.visibility = View.VISIBLE
        } else {
            playRing.visibility = View.GONE
            playPct.visibility = View.GONE
            waitLine.visibility = View.GONE
            btnPlay.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            btnPlay.contentDescription = getString(if (playing) R.string.pause else R.string.play)
        }

        // Bandeau d'enchaînement pendant les 10 s de silence
        if (c != null && playing && inChainPause(c)) {
            val next = store.episode(c.getMediaItemAt(c.currentMediaItemIndex + 1).mediaId)
            val left = ((c.duration.coerceAtLeast(0) - c.currentPosition + 999) / 1000).coerceAtLeast(1)
            nextText.text = "${next?.displayTitle() ?: "Émission suivante"} dans $left s"
            nextBar.visibility = View.VISIBLE
        } else {
            nextBar.visibility = View.GONE
        }
    }

    private fun refreshList() {
        if (holding) { listDirty = true; return } // pas de reconstruction pendant un appui long
        listDirty = false

        val chrono = store.episodes().sortedBy { it.pubDateMs }
        val curId = currentId()
        val ci = chrono.indexOfFirst { it.guid == curId }
        val dl = store.downloading()
        val c = controller

        rows.removeAllViews()
        var previousWeek: LocalDate? = null
        for (ep in store.visibleEpisodes().sortedBy { it.pubDateMs }) {
            // Séparation entre deux semaines
            val week = weekStart(ep)
            if (previousWeek != null && week != previousWeek) {
                val sep = layoutInflater.inflate(R.layout.item_week, rows, false) as TextView
                sep.text = "Semaine du ${week.format(WEEK_FMT)}"
                rows.addView(sep)
            }
            previousWeek = week

            val v = layoutInflater.inflate(R.layout.item_episode, rows, false)
            val isCur = ep.guid == curId

            // Pourcentage écouté (en direct pour l'émission chargée dans le lecteur)
            val pct = if (c != null && c.currentMediaItem?.mediaId == ep.guid && ep.durationMs > 0 &&
                !store.isDone(ep)
            ) {
                ((c.currentPosition * 100) / ep.durationMs).toInt().coerceIn(0, 99)
            } else {
                store.percent(ep)
            }
            v.findViewById<TextView>(R.id.pct).apply {
                text = "$pct %"
                setTextColor(
                    getColor(
                        when {
                            pct >= 100 -> R.color.ok
                            pct > 0 -> R.color.red
                            else -> R.color.soft
                        }
                    )
                )
            }

            v.findViewById<TextView>(R.id.title).text = ep.displayTitle()

            // Étiquette : en cours, n-1, n+1, n+2, n+3
            val chip = v.findViewById<TextView>(R.id.chip)
            val k = if (ci >= 0) chrono.indexOf(ep) - ci else Int.MIN_VALUE
            val role = when {
                k == 0 -> "en cours"
                k == -1 -> "n-1"
                k in 1..3 -> "n+$k"
                else -> null
            }
            if (role != null) {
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

            v.findViewById<TextView>(R.id.dur).text = formatHuman(ep.durationMs)

            // Petite icône du fichier : sur le téléphone, en ligne, ou téléchargement
            val icon = v.findViewById<ImageView>(R.id.fileIcon)
            val filePct = v.findViewById<TextView>(R.id.filePct)
            val color: Int
            when {
                dl != null && dl.first == ep.guid -> {
                    icon.setImageResource(R.drawable.ic_download)
                    filePct.visibility = View.VISIBLE
                    filePct.text = "${dl.second}%"
                    color = getColor(R.color.soft)
                }
                store.isDownloaded(ep.guid) -> {
                    icon.setImageResource(R.drawable.ic_phone_check)
                    color = getColor(R.color.ok)
                }
                else -> {
                    icon.setImageResource(R.drawable.ic_cloud)
                    color = getColor(R.color.soft)
                }
            }
            icon.imageTintList = ColorStateList.valueOf(color)

            v.findViewById<TextView>(R.id.guests).apply {
                if (ep.guests.isEmpty()) visibility = View.GONE else text = ep.guests
            }

            if (isCur) v.setBackgroundColor(getColor(R.color.tint))
            attachTouch(v, ep)
            rows.addView(v)
        }

        cacheText.text = "✓ Sur le téléphone : ${store.fileCount()} émissions · ${store.cacheMb()} Mo " +
            "(la précédente, celle en cours et les 3 suivantes)"
        updatePlayerUi()
    }

    private fun weekStart(ep: Episode): LocalDate =
        Instant.ofEpochMilli(ep.pubDateMs).atZone(PARIS).toLocalDate().with(DayOfWeek.MONDAY)

    companion object {
        const val EXTRA_FROM_NOTIFICATION = "from_notification"
        private const val LONG_PRESS_MS = 5_000L
        private const val BIG_JUMP_MS = 5 * 60_000L
        private val PARIS: ZoneId = ZoneId.of("Europe/Paris")
        private val WEEK_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMMM", Locale.FRANCE)
    }
}

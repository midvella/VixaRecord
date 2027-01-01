package io.github.midvella.vixarecord.capture

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.*
import android.service.quicksettings.TileService
import android.util.Log
import android.widget.Toast
import io.github.midvella.vixarecord.R
import io.github.midvella.vixarecord.domain.Sound
import io.github.midvella.vixarecord.storage.*
import io.github.midvella.vixarecord.ui.Studio

object Live {
    var status = Status()
        private set
    val observers = mutableSetOf<(Status, Boolean) -> Unit>()
    fun set(context: Context, value: Status, clipSaved: Boolean = false) {
        val changed = status.phase != value.phase
        status = value
        if (changed) Log.d("VixaRecord", "Phase ${value.phase}")
        observers.toList().forEach { it(value, clipSaved) }
        if (changed) TileService.requestListeningState(context, ComponentName(context, Shortcut::class.java))
    }
}

enum class Command { START, PAUSE, RESUME, STOP, SAVE, SKIP, SCREENSHOT }

fun Context.command(which: Command, consent: Intent? = null) {
    val request = Intent(this, CaptureService::class.java).setAction(which.name)
    if (consent != null) startForegroundService(request.putExtra("consent", consent))
    else startService(request)
}

class CaptureService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("VixaCapture")
    private lateinit var worker: Handler
    private lateinit var alerts: Alerts
    private var session: Session? = null
    private var running = false
    private var overlay: Overlay? = null
    private val quiet by lazy { QuietMode(this) }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) worker.post { session?.stop() }
        }
    }

    override fun attachBaseContext(base: Context) = super.attachBaseContext(Preferences.localized(base))
    override fun onBind(intent: Intent?) = null

    override fun onCreate() {
        super.onCreate()
        thread.start()
        worker = Handler(thread.looper)
        alerts = Alerts(this)
    }

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == Command.START.name && !running) {
            try {
                val consent = checkNotNull(intent.getParcelableExtra<Intent>("consent"))
                launch(consent)
            } catch (e: Exception) {
                Log.e("VixaRecord", "Consent or service unavailable", e)
                complete(e.problemOr(Problem.PROJECTION))
            }
        } else if (running) {
            worker.post {
                when (action) {
                    Command.SKIP.name -> session?.skip()
                    Command.SAVE.name -> session?.saveReplay()
                    Command.SCREENSHOT.name -> session?.screenshot()
                    Command.STOP.name -> session?.stop()
                    Command.PAUSE.name -> session?.pause()
                    Command.RESUME.name -> session?.resume()
                }
            }
        } else stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun launch(consent: Intent) {
        val prefs = Preferences(this)
        val profile = prefs.profile
        val controls = prefs.controls
        if (profile.sound != Sound.SILENT)
            check(checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= 30 && profile.sound.mic)
            types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        val initial = Status(Phase.PREPARING, replaySeconds = controls.replaySeconds)
        startForeground(Alerts.ACTIVE, alerts.controls(initial), types)
        alerts.clearResult()
        running = true
        Live.set(this, initial)
        if (profile.lockStop) {
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenOff, filter, RECEIVER_NOT_EXPORTED)
            else registerReceiver(screenOff, filter)
        }
        val projection = checkNotNull(getSystemService(MediaProjectionManager::class.java)
            .getMediaProjection(Activity.RESULT_OK, consent))
        overlay = Overlay(this, controls.bubbleOpacity)
        quiet.restore()
        if (controls.quiet && !quiet.enable()) toast(R.string.quiet_denied)
        val capture = Session(this, worker, projection, profile, controls,
            notice = { id -> main.post { toast(id) } },
            report = { state -> main.post {
                if (running) {
                    if (state.phase != Live.status.phase || state.phase == Phase.COUNTDOWN ||
                        state.encoding != Live.status.encoding)
                        alerts.update(state)
                    overlay?.render(state)
                    Live.set(this, state)
                }
            } },
            saved = { uri -> main.post {
                alerts.saved(uri)
                Live.set(this, Live.status, clipSaved = true)
            } },
            muted = { main.post { toast(R.string.silent_error) } },
            ended = { failed -> main.post { complete(failed) } })
        worker.post {
            session = capture
            capture.start()
        }
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    private fun complete(error: Problem?) {
        running = false
        overlay?.close()
        quiet.restore()
        if (error != null) {
            toast(error.text)
            alerts.failure(error.text)
        }
        Live.set(this, Status())
        runCatching { unregisterReceiver(screenOff) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        overlay?.close()
        quiet.restore()
        if (running) {
            running = false
            worker.post { session?.stop() }
        }
        if (Live.status.phase != Phase.READY) Live.set(this, Status())
        thread.quitSafely()
        super.onDestroy()
    }
}

private class Alerts(private val app: Context) {
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

    init {
        // Android keeps the sound settings of existing channel IDs across app upgrades.
        fun quietChannel(id: String, label: Int) =
            NotificationChannel(id, app.getString(label), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        manager.createNotificationChannels(listOf(
            quietChannel(CAPTURE, R.string.studio), quietChannel(CLIPS, R.string.library)
        ))
    }

    private fun base(channel: String) = Notification.Builder(app, channel)
        .setOnlyAlertOnce(true)
        .setSmallIcon(R.drawable.symbol).setColor(0xff7456c8.toInt())
        .setContentIntent(activity(Intent(app, Studio::class.java), 0))

    private fun activity(intent: Intent, id: Int) = PendingIntent.getActivity(app, id, intent, flags)
    private fun action(label: Int, intent: PendingIntent) =
        Notification.Action.Builder(null, app.getString(label), intent).build()
    private fun control(label: Int, command: Command) = action(label, PendingIntent.getService(app,
        command.ordinal, Intent(app, CaptureService::class.java).setAction(command.name), flags))

    private fun saveReplay(seconds: Int) = Notification.Action.Builder(null,
        app.getString(R.string.save_last, seconds), PendingIntent.getService(app, Command.SAVE.ordinal,
            Intent(app, CaptureService::class.java).setAction(Command.SAVE.name), flags)).build()

    fun controls(state: Status): Notification {
        val text = app.getString(when (state.phase) {
            Phase.COUNTDOWN -> R.string.counting
            Phase.LIVE -> if (state.replaySeconds > 0) R.string.buffering else R.string.live
            Phase.PAUSED -> R.string.paused
            Phase.SAVING -> R.string.saving
            else -> R.string.preparing
        })
        val note = base(CAPTURE).setOngoing(true)
            .setContentTitle(if (state.phase == Phase.COUNTDOWN) "$text · ${state.seconds}" else text)
        if (Build.VERSION.SDK_INT >= 31)
            note.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        if (state.phase == Phase.COUNTDOWN) note.addAction(control(R.string.skip, Command.SKIP))
        if (state.active) {
            if (state.replaySeconds > 0) note.addAction(saveReplay(state.replaySeconds))
            val live = state.phase == Phase.LIVE
            val plan = checkNotNull(state.encoding)
            val rate = "%.1f".format(plan.bits / 1_000_000.0)
            note.setUsesChronometer(live).setWhen(System.currentTimeMillis() - state.seconds * 1000)
                .setShowWhen(live)
                .setContentText(if (live) "${plan.codec.label}  ·  ${plan.fps} fps  ·  $rate Mbps" else duration(state.seconds))
                .addAction(if (live) control(R.string.pause, Command.PAUSE) else control(R.string.resume, Command.RESUME))
        }
        if (state.phase != Phase.SAVING)
            note.addAction(control(if (state.active) R.string.stop else R.string.cancel, Command.STOP))
        return note.build()
    }

    fun update(state: Status) = manager.notify(ACTIVE, controls(state))
    fun clearResult() = manager.cancel(RESULT)

    fun failure(message: Int) {
        val text = app.getString(message)
        manager.notify(RESULT, base(CLIPS).setContentTitle(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setAutoCancel(true).build())
    }
    fun saved(uri: Uri) {
        val id = uri.hashCode()
        val delete = Intent(app, Studio::class.java).setAction(Studio.DELETE).setData(uri)
        val note = base(CLIPS).setContentTitle(app.getString(R.string.saved))
            .setContentText("Movies/VixaRecord").setAutoCancel(true)
            .setContentIntent(activity(Clips.play(uri), id))
            .addAction(action(R.string.share, activity(Clips.share(listOf(uri)), id)))
            .addAction(action(R.string.delete, activity(delete, id)))
        manager.notify(RESULT, note.build())
    }

    companion object {
        const val ACTIVE = 1
        private const val RESULT = 2
        private const val CAPTURE = "capture_silent"
        private const val CLIPS = "clips_silent"
    }
}

fun duration(seconds: Long) = "%02d:%02d:%02d".format(java.util.Locale.ROOT,
    seconds / 3600, seconds / 60 % 60, seconds % 60)

package com.israk.jobprep

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/** A piece of speech in one language. */
class Speech(val text: String, val english: Boolean)

/** One thing to hear: [ask] comes first, then a pause, then [reply]. */
class Spoken(val show: String, val answer: String, val ask: List<Speech>, val reply: List<Speech>)

/** [from]: the screen it was started on. [gap]: milliseconds before the answer. */
class Playlist(val title: String, val from: String, val items: List<Spoken>, var at: Int, var rate: Float, var gap: Long)

/** Reads questions and answers aloud with the phone's own voice, also when the screen is off. Everything here happens on the main thread. */
class ListenService : Service() {
    companion object {
        var current: ListenService? = null; private set
        /** The list is too long for an intent, so it waits here until the service has started. */
        private var wanted: Playlist? = null
        const val PREV = "prev"; const val PLAY = "play"; const val PAUSE = "pause"; const val NEXT = "next"; const val STOP = "stop"
        private const val CHANNEL = "listen"
        private const val NOTICE = 4
        /** After this long pause the notice goes away by itself. */
        private const val PATIENCE = 20 * 60_000L

        fun start(c: Context, list: Playlist) {
            current?.let { it.begin(list); return }
            wanted = list
            Context::class.java.getMethod("startForegroundService", Intent::class.java).invoke(c, Intent(c, ListenService::class.java))
        }
    }

    private val app get() = application as App
    private val main = Handler(Looper.getMainLooper())
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    private val awake by lazy { (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jobprep:listen").apply { setReferenceCounted(false) } }
    private var voice: TextToSpeech? = null
    private var ready = false
    /** The phone's voice did not answer, so it has to be asked again. */
    private var broken = false
    private var bangla: Locale? = null
    private var english: Locale? = null
    /** The language the voice was told last. Telling it again takes time. */
    private var spoken: Locale? = null
    private var session: MediaSession? = null

    var list: Playlist? = null; private set
    var playing = false; private set
    /** True from the moment the answer is read. */
    var answered = false; private set
    /** "voice" when the phone has no voice that can read this. */
    var problem: String? = null; private set
    /** Counts every new beginning, so a late word from the voice about an earlier one is ignored. */
    private var turn = 0
    private var errors = 0
    /** Paused because another app wants to be heard, not by the person. */
    private var held = false

    private val focus = AudioManager.OnAudioFocusChangeListener { c ->
        main.post {
            when (c) {
                AudioManager.AUDIOFOCUS_GAIN -> if (held) act(PLAY)
                AudioManager.AUDIOFOCUS_LOSS -> pause()
                else -> if (playing) { pause(); held = true }
            }
        }
    }
    /** The earphones were pulled out: nobody around should have to listen. */
    private val unplugged = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { pause() } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        session = try {
            MediaSession(this, "JobPrep").apply {
                setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() = act(PLAY); override fun onPause() = act(PAUSE); override fun onStop() = act(STOP)
                    override fun onSkipToNext() = act(NEXT); override fun onSkipToPrevious() = act(PREV)
                }, main)
                isActive = true
            }
        } catch (e: Exception) { null }
        try { registerReceiver(unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)) } catch (e: Exception) { }
        connect()
    }

    /** Asks for the phone's voice. The answer comes a moment later. */
    private fun connect() {
        broken = false
        voice = TextToSpeech(this, TextToSpeech.OnInitListener { s -> main.post { if (s == TextToSpeech.SUCCESS) prepare() else { broken = true; fail("the voice did not start") } } })
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android closes an app that does not show its notice right after this start.
        try { startForeground(NOTICE, notice()) } catch (e: Exception) { app.diary.add("listening refused: $e"); stopSelf(); return START_NOT_STICKY }
        current = this
        val next = wanted; wanted = null
        if (next != null) begin(next) else intent?.action?.let(::act)
        if (list == null) finish()
        return START_NOT_STICKY
    }

    /** Looks which voices the phone has. The person may have loaded one just now. */
    private fun voices() {
        val v = voice ?: return
        fun can(l: Locale) = try { v.isLanguageAvailable(l) >= TextToSpeech.LANG_AVAILABLE } catch (e: Exception) { false }
        bangla = listOf(Locale("bn", "BD"), Locale("bn", "IN"), Locale("bn")).firstOrNull(::can)
        english = listOf(Locale.UK, Locale.US, Locale.ENGLISH).firstOrNull(::can)
        app.diary.add("listening: voices ${bangla ?: "no Bangla"}, ${english ?: "no English"}")
    }

    private fun prepare() {
        val v = voice ?: return
        voices(); spoken = null
        v.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        v.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { main.post { heard(id, false) } }
            override fun onDone(id: String) { main.post { heard(id, true) } }
            @Deprecated("Still called by Android") override fun onError(id: String) { main.post { failed(id) } }
        })
        ready = true
        if (playing) speak()
    }

    fun begin(l: Playlist) { list = l; problem = null; errors = 0; play() }

    /** From the buttons on the screen, in the notice, or on the earphones. */
    fun act(what: String) {
        when (what) { PLAY -> play(); PAUSE -> { held = false; pause() }; NEXT -> go(1); PREV -> go(-1); STOP -> finish() }
    }

    private fun play() {
        if (list == null) return
        if (!playing) silence()
        held = false; playing = true; problem = null
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        if (broken) { voice?.shutdown(); connect() }
        if (ready && (bangla == null || english == null)) voices()
        if (ready) speak() else show()
    }

    private fun pause() {
        if (!playing) return
        playing = false; val mine = ++turn; voice?.stop(); if (awake.isHeld) awake.release(); show()
        main.postDelayed({ if (turn == mine && !playing) finish() }, PATIENCE)
    }

    /** The voice belongs to another app, and Android gives the buttons on the earphones to the app that made the last sound. So this one makes a sound that nobody hears. */
    private fun silence() {
        try {
            val n = 8000; val t = AudioTrack(AudioManager.STREAM_MUSIC, n, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT, n * 2, AudioTrack.MODE_STATIC)
            t.write(ShortArray(n), 0, n); t.play(); main.postDelayed({ try { t.release() } catch (e: Exception) { } }, 1500)
        } catch (e: Exception) { }
    }

    private fun go(by: Int) {
        val l = list ?: return
        if (by > 0 && l.at >= l.items.size - 1) return finish()
        l.at = (l.at + by).coerceIn(0, l.items.size - 1); answered = false
        if (playing) speak() else show()
    }

    fun change(rate: Float, gap: Long) { list?.let { it.rate = rate; it.gap = gap }; if (playing && ready) speak() }

    /** A voice that breaks must not take the app's other work down with it. */
    private fun speak() = try { queue() } catch (e: Exception) { app.note(e); fail("the voice broke") }

    /** Puts one question, the pause and its answer into the voice's queue. Whatever it was saying stops. */
    private fun queue() {
        val v = voice ?: return; val l = list ?: return; val e = l.items.getOrNull(l.at) ?: return finish()
        if (bangla == null && (e.ask + e.reply).any { !it.english }) return fail("no Bangla voice")
        turn++; answered = false
        awake.acquire(5 * 60_000L)
        v.setSpeechRate(l.rate)
        var fine = true
        fun say(p: Speech, id: String, first: Boolean) {
            val way = (if (p.english) english ?: bangla else bangla) ?: Locale.ENGLISH
            if (way != spoken) { v.language = way; spoken = way }
            if (v.speak(p.text, if (first) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "$turn/$id") != TextToSpeech.SUCCESS) fine = false
        }
        e.ask.forEachIndexed { i, p -> say(p, "ask", i == 0) }
        v.playSilentUtterance(l.gap, TextToSpeech.QUEUE_ADD, "$turn/gap")
        e.reply.forEach { say(it, "reply", false) }
        v.playSilentUtterance(1200, TextToSpeech.QUEUE_ADD, "$turn/end")
        if (fine) show() else failed("$turn/ask")
    }

    private fun mine(id: String) = playing && id.substringBefore('/') == turn.toString()

    private fun heard(id: String, done: Boolean) {
        if (!mine(id)) return
        if (id.endsWith("/reply") && !answered) { answered = true; errors = 0; show() }
        if (id.endsWith("/end") && done) { val l = list ?: return; if (l.at >= l.items.size - 1) finish() else { l.at++; speak() } }
    }

    private fun failed(id: String) {
        if (!mine(id)) return
        if (++errors > 3) fail("the voice could not read") else go(1)
    }

    private fun fail(why: String) { app.diary.add("listening: $why"); problem = "voice"; pause(); playing = false; show() }

    // ---- the notice ----

    private fun show() {
        val l = list ?: return
        try {
            session?.setPlaybackState(PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f).build())
            session?.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, l.items.getOrNull(l.at)?.show.orEmpty()).putString(MediaMetadata.METADATA_KEY_ARTIST, "${l.title}, ${l.at + 1} of ${l.items.size}").build())
        } catch (e: Exception) { }
        (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTICE, notice())
    }

    private fun notice(): Notification {
        val l = list
        fun button(icon: Int, label: String, what: String, code: Int) = Notification.Action.Builder(Icon.createWithResource(this, icon), label, PendingIntent.getService(this, code, Intent(this, ListenService::class.java).setAction(what), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).build()
        val style = Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2); session?.let { style.setMediaSession(it.sessionToken) }
        // 2 = low importance: visible, without sound.
        return Notices.builder(this, CHANNEL, "Listening", 2).setSmallIcon(R.drawable.ic_notice).setContentTitle(l?.items?.getOrNull(l.at)?.show ?: "Listening").setContentText(l?.let { "${it.title}, ${it.at + 1} of ${it.items.size}" } ?: "Job Prep")
            .setContentIntent(Nudger.open(this, l?.from ?: "today", 45)).setDeleteIntent(PendingIntent.getService(this, 46, Intent(this, ListenService::class.java).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)).setOngoing(playing).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(button(R.drawable.ic_prev, "Previous", PREV, 41)).addAction(if (playing) button(R.drawable.ic_pause, "Pause", PAUSE, 42) else button(R.drawable.ic_play, "Play", PLAY, 42)).addAction(button(R.drawable.ic_next, "Next", NEXT, 43)).addAction(button(android.R.drawable.ic_menu_close_clear_cancel, "Stop", STOP, 44))
            .setStyle(style).build()
    }

    private fun finish() { if (current === this) current = null; playing = false; turn++; voice?.stop(); stopForeground(true); stopSelf() }

    override fun onDestroy() {
        if (current === this) current = null
        playing = false; turn++
        try { voice?.stop(); voice?.shutdown() } catch (e: Exception) { }
        voice = null
        try { unregisterReceiver(unplugged) } catch (e: Exception) { }
        audio.abandonAudioFocus(focus); session?.release()
        if (awake.isHeld) awake.release()
        super.onDestroy()
    }
}

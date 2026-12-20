package uk.jaryah.qurandrive;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/**
 * Qur'an radio: al-Husary's radio-broadcast murattal (quranicaudio "iza3a"), one file per surah,
 * looping over a list of surahs. Runs as a media foreground service, so it keeps playing with the
 * screen off and in the background, with lock-screen / Bluetooth controls.
 * Remembers the surah and the position inside it.
 */
public class RadioService extends Service implements AudioManager.OnAudioFocusChangeListener {

    public interface Listener { void onState(boolean playing, boolean loading, int surah, int index, int count, String error); }
    static Listener listener;
    static RadioService inst;

    static final String A_START = "start", A_PLAY = "play", A_PAUSE = "pause", A_NEXT = "next", A_PREV = "prev", A_STOP = "stop";
    private static final String[] BASES = {
            "https://download.quranicaudio.com/quran/mahmood_khaleel_al-husaree_iza3a/" };
    private static final String CH = "radio";

    private int[] surahs = { 1 };
    private String[] names = new String[115];
    private int idx = 0, base = 0, fails = 0;
    private MediaPlayer mp;
    boolean playing = false; private boolean prepared = false, resumeOnGain = false;
    private String error = null;
    private MediaSession session;
    private AudioManager am;
    private AudioFocusRequest afr;
    private final Handler h = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;

    private final BroadcastReceiver noisy = new BroadcastReceiver() {   // headphones / car Bluetooth gone → pause
        @Override public void onReceive(Context c, Intent i) { pause(); }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        inst = this;
        prefs = getSharedPreferences("radio", MODE_PRIVATE);
        am = (AudioManager) getSystemService(AUDIO_SERVICE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "Qur'an radio", NotificationManager.IMPORTANCE_LOW));
        session = new MediaSession(this, "QuranRadio");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { play(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { skip(1); }
            @Override public void onSkipToPrevious() { skip(-1); }
            @Override public void onStop() { stopAll(); }
        });
        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String a = i == null ? A_PLAY : String.valueOf(i.getAction());
        foreground();   // must be called within seconds of startForegroundService
        switch (a) {
            case A_START:
                int[] s = i.getIntArrayExtra("surahs");
                String[] n = i.getStringArrayExtra("names");
                if (s != null && s.length > 0) surahs = s;
                if (n != null) names = n;
                int last = prefs.getInt("surah", surahs[0]);
                idx = 0;
                for (int k = 0; k < surahs.length; k++) if (surahs[k] == last) { idx = k; break; }
                if (surahs[idx] != last) prefs.edit().putInt("surah", surahs[idx]).putInt("ms", 0).apply();
                play();
                break;
            case A_PAUSE: pause(); break;
            case A_NEXT: skip(1); break;
            case A_PREV: skip(-1); break;
            case A_STOP: stopAll(); break;
            default: play();
        }
        return START_NOT_STICKY;
    }

    private String url(int s) { return BASES[base] + String.format("%03d", s) + ".mp3"; }

    void play() {
        if (!focus()) return;
        playing = true; error = null;
        session.setActive(true);
        if (mp != null && prepared) { mp.start(); update(); return; }
        load(prefs.getInt("surah", surahs[idx]) == surahs[idx] ? prefs.getInt("ms", 0) : 0);
    }

    private void load(int ms) {
        release();
        prepared = false;
        mp = new MediaPlayer();
        mp.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
        mp.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        final MediaPlayer me = mp;
        try {
            mp.setDataSource(url(surahs[idx]));
            mp.setOnPreparedListener(p -> {
                if (p != mp) return;
                prepared = true; fails = 0;
                if (ms > 0) p.seekTo(ms);
                if (playing) p.start();
                update();
            });
            mp.setOnCompletionListener(p -> {
                if (p != mp) return;
                idx = (idx + 1) % surahs.length;
                save(0);
                load(0);
            });
            mp.setOnErrorListener((p, what, extra) -> {
                if (p != me) return true;
                fails++;
                base = (base + 1) % BASES.length;          // try the mirror next
                error = fails > 2 ? "No connection: retrying" : null;
                final int at = prefs.getInt("ms", 0);
                h.postDelayed(() -> { if (playing && mp == me) load(at); }, Math.min(30000, 2000L * fails));
                update();
                return true;
            });
            mp.prepareAsync();
        } catch (Exception e) {
            error = "Could not play"; update();
        }
        update();
    }

    void pause() {
        playing = false;
        if (mp != null && prepared && mp.isPlaying()) { save(mp.getCurrentPosition()); mp.pause(); }
        update();
    }

    void skip(int d) {
        // next = start of the next surah; previous = back to the start of this surah, or the one before if near its start
        int pos = (mp != null && prepared) ? mp.getCurrentPosition() : 0;
        if (d < 0 && pos > 5000) { save(0); if (mp != null && prepared) { mp.seekTo(0); update(); return; } }
        else idx = (idx + d + surahs.length) % surahs.length;
        save(0);
        if (playing) load(0); else { release(); update(); }
    }

    void stopAll() {
        if (mp != null && prepared) save(mp.getCurrentPosition());
        playing = false;
        release();
        if (afr != null) am.abandonAudioFocusRequest(afr);
        session.setActive(false);
        update();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void save(int ms) { prefs.edit().putInt("surah", surahs[idx]).putInt("ms", ms).apply(); }

    private void release() { if (mp != null) { try { mp.release(); } catch (Exception ignored) {} mp = null; prepared = false; } }

    private boolean focus() {
        if (afr == null) afr = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setOnAudioFocusChangeListener(this).setWillPauseWhenDucked(true).build();
        return am.requestAudioFocus(afr) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    @Override public void onAudioFocusChange(int f) {
        switch (f) {
            case AudioManager.AUDIOFOCUS_LOSS: pause(); break;
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT:
            case AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK:   // a call or a sat-nav prompt: pause, then carry on
                if (playing) { resumeOnGain = true; pause(); } break;
            case AudioManager.AUDIOFOCUS_GAIN:
                if (resumeOnGain) { resumeOnGain = false; play(); } break;
        }
    }

    private String title() { int s = surahs[idx]; return (s < names.length && names[s] != null ? names[s] : "Surah " + s); }

    private void update() {
        boolean loading = playing && !prepared;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_STOP)
                .setState(loading ? PlaybackState.STATE_BUFFERING : playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        mp != null && prepared ? mp.getCurrentPosition() : 0, 1f).build());
        session.setMetadata(new android.media.MediaMetadata.Builder()
                .putString(android.media.MediaMetadata.METADATA_KEY_TITLE, title())
                .putString(android.media.MediaMetadata.METADATA_KEY_ARTIST, "al-Husary · Qur'an radio").build());
        getSystemService(NotificationManager.class).notify(1, notification());
        if (listener != null) listener.onState(playing, loading, surahs[idx], idx, surahs.length, error);
    }

    private PendingIntent pi(String action, int code) {
        return PendingIntent.getService(this, code, new Intent(this, RadioService.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification notification() {
        Intent open = getPackageManager().getLaunchIntentForPackage(getPackageName());
        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title())
                .setContentText(error != null ? error : "al-Husary · Qur'an radio")
                .setContentIntent(PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE))
                .setDeleteIntent(pi(A_STOP, 5))
                .setOngoing(playing)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .addAction(new Notification.Action.Builder(null, "Previous", pi(A_PREV, 1)).build())
                .addAction(new Notification.Action.Builder(null, playing ? "Pause" : "Play", pi(playing ? A_PAUSE : A_PLAY, 2)).build())
                .addAction(new Notification.Action.Builder(null, "Next surah", pi(A_NEXT, 3)).build())
                .setStyle(new Notification.MediaStyle().setMediaSession(session.getSessionToken()).setShowActionsInCompactView(0, 1, 2));
        return b.build();
    }

    private void foreground() {
        Notification n = notification();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        else startForeground(1, n);
    }

    @Override public void onDestroy() {
        if (mp != null && prepared) save(mp.getCurrentPosition());
        release();
        try { unregisterReceiver(noisy); } catch (Exception ignored) {}
        session.release();
        inst = null;
        if (listener != null) listener.onState(false, false, surahs[idx], idx, surahs.length, null);
        super.onDestroy();
    }
}

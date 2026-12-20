package uk.jaryah.qurandrive;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import java.util.ArrayList;
import android.view.KeyEvent;
import android.view.WindowManager;

import com.getcapacitor.JSObject;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;

/**
 * Hands-free helpers for driving:
 *  - media buttons (car Bluetooth / headset) → "button" events {action: hint|next|prev}
 *  - dim(): turns the window brightness right down for the audio-only mode
 *  - quiet(): mutes the system/notification streams so the speech recogniser's
 *    start/stop earcon is not heard on every restart
 * No extra libraries: framework MediaSession only.
 */
@CapacitorPlugin(name = "DriveAudio")
public class DriveAudioPlugin extends Plugin {

    private MediaSession session;

    /* ---------- fast listening loop ----------
       One SpeechRecognizer kept alive and restarted from Java the moment a run ends
       (no JS round trip, no destroy/create), with a longer silence window so a short
       breath does not end the run. Events: "speech" {text, final}, "silent", "state" {live}. */
    private SpeechRecognizer sr;
    private boolean looping = false;
    private String lang = "ar-SA";
    private final Handler main = new Handler(Looper.getMainLooper());
    private String lastPartial = "";
    private ArrayList<String> bias = new ArrayList<>();

    @PluginMethod
    public void listenStart(PluginCall call) {
        lang = call.getString("lang", "ar-SA");
        bias = new ArrayList<>();
        try { if (call.getArray("bias") != null) for (Object o : call.getArray("bias").toList()) bias.add(String.valueOf(o)); } catch (Exception ignored) {}
        main.post(() -> {
            try {
                if (!SpeechRecognizer.isRecognitionAvailable(getContext())) { call.reject("No speech recognition on this phone"); return; }
                if (sr == null) {
                    sr = SpeechRecognizer.createSpeechRecognizer(getContext());
                    sr.setRecognitionListener(listener);
                }
                looping = true;
                run();
                call.resolve();
            } catch (Exception e) { call.reject(e.getMessage()); }
        });
    }

    @PluginMethod
    public void listenStop(PluginCall call) {
        main.post(() -> { stopLoop(); call.resolve(); });
    }

    private void stopLoop() {
        looping = false;
        main.removeCallbacksAndMessages(null);
        if (sr != null) { try { sr.cancel(); sr.destroy(); } catch (Exception ignored) {} sr = null; }
        state(false);
    }

    private void run() {
        if (!looping || sr == null) return;
        lastPartial = "";
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, getContext().getPackageName());
        i.putExtra("android.speech.extra.DICTATION_MODE", true);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2500);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 10000);
        // Android 13+: nudge the recogniser towards the voice-command words (ignored where unsupported)
        if (android.os.Build.VERSION.SDK_INT >= 33 && !bias.isEmpty()) i.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, bias);
        try { sr.startListening(i); } catch (Exception e) { again(250); }
    }

    private void again(long ms) {
        if (!looping) return;
        main.removeCallbacksAndMessages(null);
        main.postDelayed(this::run, ms);
    }

    private void state(boolean live) { JSObject d = new JSObject(); d.put("live", live); notifyListeners("state", d); }

    private void speech(String text, boolean fin) {
        JSObject d = new JSObject(); d.put("text", text); d.put("final", fin); notifyListeners("speech", d);
    }

    private static String first(Bundle b) {
        if (b == null) return "";
        ArrayList<String> m = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return (m == null || m.isEmpty() || m.get(0) == null) ? "" : m.get(0);
    }

    private final RecognitionListener listener = new RecognitionListener() {
        @Override public void onReadyForSpeech(Bundle p) { state(true); }
        @Override public void onBeginningOfSpeech() {}
        @Override public void onRmsChanged(float db) {}
        @Override public void onBufferReceived(byte[] b) {}
        @Override public void onEndOfSpeech() { state(false); }
        @Override public void onEvent(int t, Bundle p) {}
        @Override public void onPartialResults(Bundle b) {
            String t = first(b);
            if (!t.isEmpty() && !t.equals(lastPartial)) { lastPartial = t; speech(t, false); }
        }
        @Override public void onResults(Bundle b) {
            String t = first(b);
            if (t.isEmpty()) t = lastPartial;
            if (t.isEmpty()) notifyListeners("silent", new JSObject()); else speech(t, true);
            again(0);
        }
        @Override public void onError(int err) {
            state(false);
            switch (err) {
                case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                    looping = false; notifyListeners("denied", new JSObject()); return;
                case SpeechRecognizer.ERROR_NO_MATCH:
                case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                    if (!lastPartial.isEmpty()) speech(lastPartial, true); else notifyListeners("silent", new JSObject());
                    again(0); return;
                case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    try { sr.cancel(); } catch (Exception ignored) {}
                    again(150); return;
                default:   // network, client, server, audio: short back-off, keep going
                    if (!lastPartial.isEmpty()) speech(lastPartial, true);
                    again(400);
            }
        }
    };
    private boolean muted = false;
    private static final int[] QUIET_STREAMS = { AudioManager.STREAM_SYSTEM, AudioManager.STREAM_NOTIFICATION };

    @PluginMethod
    public void startSession(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            try {
                if (session == null) {
                    session = new MediaSession(getContext(), "QuranDrive");
                    session.setCallback(new MediaSession.Callback() {
                        @Override public boolean onMediaButtonEvent(Intent i) {
                            KeyEvent ev = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                            if (ev == null || ev.getAction() != KeyEvent.ACTION_DOWN || ev.getRepeatCount() > 0) return true;
                            switch (ev.getKeyCode()) {
                                case KeyEvent.KEYCODE_MEDIA_NEXT: send("next"); break;
                                case KeyEvent.KEYCODE_MEDIA_PREVIOUS: send("prev"); break;
                                case KeyEvent.KEYCODE_MEDIA_PLAY:
                                case KeyEvent.KEYCODE_MEDIA_PAUSE:
                                case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
                                case KeyEvent.KEYCODE_HEADSETHOOK: send("hint"); break;
                                default: return super.onMediaButtonEvent(i);
                            }
                            return true;
                        }
                        // Some cars send transport controls instead of key events
                        @Override public void onPlay() { send("hint"); }
                        @Override public void onPause() { send("hint"); }
                        @Override public void onSkipToNext() { send("next"); }
                        @Override public void onSkipToPrevious() { send("prev"); }
                    });
                }
                session.setPlaybackState(new PlaybackState.Builder()
                        .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                                | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                        .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                        .build());
                session.setActive(true);
                playSilence();   // Android gives media buttons to the app that last played audio
                call.resolve();
            } catch (Exception e) {
                call.reject(e.getMessage());
            }
        });
    }

    @PluginMethod
    public void stopSession(PluginCall call) {
        getActivity().runOnUiThread(() -> {
            if (session != null) { session.setActive(false); session.release(); session = null; }
            call.resolve();
        });
    }

    @PluginMethod
    public void dim(PluginCall call) {
        final boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        getActivity().runOnUiThread(() -> {
            WindowManager.LayoutParams lp = getActivity().getWindow().getAttributes();
            lp.screenBrightness = on ? 0.01f : WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE;
            getActivity().getWindow().setAttributes(lp);
            call.resolve();
        });
    }

    @PluginMethod
    public void quiet(PluginCall call) {
        boolean on = Boolean.TRUE.equals(call.getBoolean("on", false));
        setQuiet(on);
        JSObject r = new JSObject();
        r.put("muted", muted);
        call.resolve(r);
    }

    private void setQuiet(boolean on) {
        if (on == muted) return;
        AudioManager am = (AudioManager) getContext().getSystemService(Context.AUDIO_SERVICE);
        boolean ok = true;
        for (int s : QUIET_STREAMS) {
            try { am.adjustStreamVolume(s, on ? AudioManager.ADJUST_MUTE : AudioManager.ADJUST_UNMUTE, 0); }
            catch (SecurityException e) { ok = false; }   // Do Not Disturb rules can refuse this
        }
        muted = on && ok;
        if (!on) muted = false;
    }

    private void send(String action) {
        JSObject d = new JSObject();
        d.put("action", action);
        notifyListeners("button", d);
    }

    private void playSilence() {
        new Thread(() -> {
            try {
                int rate = 8000, n = rate / 5;
                AudioTrack t = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                        .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate)
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                        .setBufferSizeInBytes(n * 2).setTransferMode(AudioTrack.MODE_STATIC).build();
                t.write(new short[n], 0, n);
                t.play();
                Thread.sleep(300);
                t.release();
            } catch (Exception ignored) {}
        }).start();
    }

    /* ---------- Qur'an radio (RadioService) ---------- */
    @Override
    public void load() {
        RadioService.listener = (playing, loading, surah, index, count, error) -> {
            JSObject d = new JSObject();
            d.put("playing", playing); d.put("loading", loading); d.put("surah", surah);
            d.put("index", index); d.put("count", count); if (error != null) d.put("error", error);
            notifyListeners("radio", d);
        };
    }

    private void radio(String action, Intent extra) {
        Intent i = extra != null ? extra : new Intent();
        i.setClass(getContext(), RadioService.class).setAction(action);
        if (RadioService.A_START.equals(action) || RadioService.A_PLAY.equals(action)) getContext().startForegroundService(i);
        else if (RadioService.inst != null) getContext().startService(i);
    }

    @PluginMethod
    public void radioStart(PluginCall call) {
        try {
            java.util.List<Integer> s = call.getArray("surahs").toList();
            int[] surahs = new int[s.size()];
            for (int k = 0; k < surahs.length; k++) surahs[k] = ((Number) (Object) s.get(k)).intValue();
            String[] names = new String[115];
            if (call.getArray("names") != null) {
                java.util.List<Object> n = call.getArray("names").toList();
                for (int k = 0; k < n.size() && k < 115; k++) names[k] = String.valueOf(n.get(k));
            }
            if (android.os.Build.VERSION.SDK_INT >= 33 && getContext().checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED)
                getActivity().requestPermissions(new String[] { android.Manifest.permission.POST_NOTIFICATIONS }, 7);
            radio(RadioService.A_START, new Intent().putExtra("surahs", surahs).putExtra("names", names));
            call.resolve();
        } catch (Exception e) { call.reject(e.getMessage()); }
    }
    @PluginMethod public void radioPlay(PluginCall call) { radio(RadioService.A_PLAY, null); call.resolve(); }
    @PluginMethod public void radioPause(PluginCall call) { radio(RadioService.A_PAUSE, null); call.resolve(); }
    @PluginMethod public void radioNext(PluginCall call) { radio(RadioService.A_NEXT, null); call.resolve(); }
    @PluginMethod public void radioPrev(PluginCall call) { radio(RadioService.A_PREV, null); call.resolve(); }
    @PluginMethod public void radioStop(PluginCall call) { radio(RadioService.A_STOP, null); call.resolve(); }
    @PluginMethod public void radioState(PluginCall call) {
        JSObject r = new JSObject(); r.put("running", RadioService.inst != null);
        r.put("playing", RadioService.inst != null && RadioService.inst.playing);
        r.put("surah", getContext().getSharedPreferences("radio", Context.MODE_PRIVATE).getInt("surah", 0));
        call.resolve(r);
    }

    @Override
    protected void handleOnDestroy() {
        stopLoop();
        setQuiet(false);
        if (session != null) { session.release(); session = null; }
    }
}

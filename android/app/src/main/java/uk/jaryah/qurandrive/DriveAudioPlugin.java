package uk.jaryah.qurandrive;

import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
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

    @Override
    protected void handleOnDestroy() {
        setQuiet(false);
        if (session != null) { session.release(); session = null; }
    }
}

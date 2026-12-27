package kr.hc.phoneadb;

import android.Manifest;
import android.annotation.TargetApi;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.function.Consumer;

/** HEAR 명령. 마이크를 켜지 않고, 듣기를 켜거나 끄지 않고, 서버로 아무것도 보내지 않는다. */
final class HearCheck {
    /** 전경 방송의 제한 시간 10초 안에 답해야 한다. */
    private static final long LIMIT_MS = 9000, METER_MS = 300;
    private static final int MAX_SECONDS = 6, BEFORE = 8;

    private HearCheck() { }

    static void status(Context c, Consumer<String> done) {
        BubbleService s = BubbleService.me;
        Hearing h = s == null ? null : s.hearing();
        if (h != null && h.on()) {
            done.accept(say(c, h, h.phoneSound()));
            return;
        }
        PhoneMeter m = new PhoneMeter();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            m.read();
            String sound = m.say();
            m.close();
            done.accept(say(c, h, sound));
        }, METER_MS);
    }

    private static String say(Context c, Hearing h, String sound) {
        return "bubble=" + (h == null ? "off" : "on") + " hearing=" + (h == null ? "OFF" : h.face())
                + " rest=" + (h == null ? "none" : h.resting())
                + " mic=" + (allowed(c) ? "allowed" : "denied")
                + " google=" + (Recognizer.installed(c, Parts.GOOGLE) ? "installed" : "missing")
                + " device=" + (Recognizer.installed(c, Parts.DEVICE) ? "installed" : "missing")
                + " sound=" + sound + " | events: " + (h == null ? "" : h.events());
    }

    private static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    static void file(Context c, String path, Consumer<String> done) {
        BubbleService s = BubbleService.me;
        byte[] all;
        if (Build.VERSION.SDK_INT < 33) {
            done.accept("refused=old-android");
            return;
        }
        if (!allowed(c)) {
            done.accept("refused=no-permission");
            return;
        }
        if (s == null) {
            done.accept("refused=off");
            return;
        }
        if (s.hearing().on()) {        // 같은 인식기를 쓰므로 듣던 말을 방해한다
            done.accept("refused=hearing");
            return;
        }
        try {
            File f = new File(String.valueOf(path));
            if (f.length() > (long) MAX_SECONDS * Mic.RATE * 2) {
                done.accept("refused=too-long");
                return;
            }
            all = Files.readAllBytes(f.toPath());
        } catch (IOException | SecurityException e) {
            done.accept("refused=unreadable");
            return;
        }
        if (!s.checking(true)) {
            done.accept("refused=background");
            return;
        }
        String[] got = new String[2];
        Runnable both = () -> {
            if (got[0] == null || got[1] == null) return;
            if (BubbleService.me == s) s.checking(false);
            done.accept(got[0] + " | " + got[1]);
        };
        // 구글은 한꺼번에 넣으면 자주 못 알아들으므로 실제로 들을 때처럼 0.1초씩 넣는다.
        one(c, "google", new Recognizer(c, Parts.GOOGLE), all, true, r -> {
            got[0] = r;
            both.run();
        });
        one(c, "device", new Recognizer(c, Parts.DEVICE), all, false, r -> {
            got[1] = r;
            both.run();
        });
    }

    @TargetApi(33)
    private static void one(Context c, String name, Recognizer r, byte[] all, boolean live, Consumer<String> done) {
        if (!Recognizer.installed(c, name.equals("google") ? Parts.GOOGLE : Parts.DEVICE)) {
            done.accept(name + " missing");
            return;
        }
        Handler ui = new Handler(Looper.getMainLooper());
        long from = SystemClock.elapsedRealtime();
        String[] text = {""};
        r.start(new Recognizer.Got() {
            @Override public void text(String t) {
                if (!t.trim().isEmpty()) text[0] = t.trim();
            }

            @Override public void done(int error) {
                ui.removeCallbacksAndMessages(null);
                r.destroy();
                done.accept(name + " ms=" + (SystemClock.elapsedRealtime() - from) + " error="
                        + (error == Recognizer.NO_ANSWER ? "no-answer" : error) + " text=" + text[0]);
            }
        });
        int beats = (all.length + Sound.BEAT - 1) / Sound.BEAT;
        for (int i = 0; i < beats; i++) {
            byte[] b = Arrays.copyOfRange(all, i * Sound.BEAT, Math.min(all.length, (i + 1) * Sound.BEAT));
            if (live) ui.postDelayed(() -> r.add(b), Math.max(0, i - BEFORE) * 100L);
            else r.add(b);
        }
        long fed = live ? Math.max(0, beats - BEFORE) * 100L : 0;
        ui.postDelayed(() -> r.end(LIMIT_MS - fed), fed);
    }
}

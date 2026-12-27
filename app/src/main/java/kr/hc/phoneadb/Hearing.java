package kr.hc.phoneadb;

import android.annotation.TargetApi;
import android.app.KeyguardManager;
import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.AudioRecordingConfiguration;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import kr.hc.phoneadb.core.Buzz;
import kr.hc.phoneadb.core.Ear;
import kr.hc.phoneadb.core.MicWord;
import kr.hc.phoneadb.core.Mute;
import kr.hc.phoneadb.core.PhoneSound;
import kr.hc.phoneadb.core.Rest;
import kr.hc.phoneadb.core.Route;
import kr.hc.phoneadb.core.Say;
import kr.hc.phoneadb.core.StopWord;
import kr.hc.phoneadb.core.Talk;
import kr.hc.phoneadb.core.Trail;

import java.time.LocalTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** 계속 듣기. 0.1초마다 소리를 받아 말을 가르고, 인식기에 넣고, 다 알아들은 말을 넘긴다. 메인 스레드에서만 쓴다. */
@TargetApi(33)
final class Hearing {
    interface Host {
        /** 폰과 앱의 형편 때문에 쉬어야 하는 까닭. 통화, 다른 녹음, 폰 소리는 여기서 직접 본다. */
        Set<Rest.Why> rests();

        /** 지금 새 요청을 받을 수 있는지 */
        boolean free();

        void send(String text);

        void stopBySpeech();

        /** 말을 듣고 대기로 바꾸었거나 다시 듣기 시작했다. */
        void turned(boolean waiting);

        void note(String text);

        /** 보일 것이 바뀌었다. */
        void changed();

        /** 오래 쉬었거나 인식기를 못 쓰게 되어 스스로 껐다. */
        void ended();
    }

    enum Look { OFF, HEARING, SPEAKING, RESTING, WAITING }

    static final String NO_RECOGNIZER = "이 폰의 음성 인식기를 쓸 수 없습니다";
    private static final long BEAT_MS = 100, SLOW_MS = 1000, GOOGLE_MS = 3000, DEVICE_MS = 4000, REOPEN_MS = 3000;

    private final Context c;
    private final Host host;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable tick = this::tick;
    private final AudioManager audio;
    private final KeyguardManager lock;
    private final Recognizer google, device;
    private final Trail trail = new Trail();
    private final Buzz buzz = new Buzz();
    private final AudioManager.AudioRecordingCallback records = new AudioManager.AudioRecordingCallback() {
        @Override public void onRecordingConfigChanged(List<AudioRecordingConfiguration> all) { records(all); }
    };

    private boolean on;
    /** 대기: "마이크 켜"만 기다린다. 다른 말은 보이지도 보내지도 않고 버린다. */
    private boolean waiting;
    private Ear ear;
    private Talk talk;
    private Route route;
    private Rest rest;
    private Mute mute;
    private PhoneSound phone;
    private PhoneMeter meter;

    private Sound sound;
    private long reopenAt;
    /** 우리가 연 녹음의 번호. 막 닫은 것이 목록에 잠깐 남아도 다른 앱으로 보지 않는다. */
    private final Set<Integer> mine = new HashSet<>();
    private boolean others, silenced;

    /** 아직 다 알아듣지 못한 말들. 맨 앞이 지금 인식하는 말이다. */
    private final ArrayDeque<Say> says = new ArrayDeque<>();
    private Route.To to;
    /** 맨 앞의 말을 인식기에 넣기 시작했는지 */
    private boolean feeding;
    private long fedAt;
    /** 지금 듣고 있거나 막 끝난 말 */
    private Say saying;
    /** 바로 보내기를 눌렀을 때 마지막이던 말. 그 뒤에 들린 말은 기다리지 않는다. */
    private Say hurried;

    Hearing(Context c, Host host) {
        this.c = c;
        this.host = host;
        audio = c.getSystemService(AudioManager.class);
        lock = c.getSystemService(KeyguardManager.class);
        google = new Recognizer(c, Parts.GOOGLE);
        device = new Recognizer(c, Parts.DEVICE);
    }

    private static long now() { return SystemClock.elapsedRealtime(); }

    static boolean possible(Context c) {
        return Build.VERSION.SDK_INT >= 33 && (Recognizer.installed(c, Parts.GOOGLE) || Recognizer.installed(c, Parts.DEVICE));
    }

    // ---- 켜고 끄기

    boolean on() { return on; }

    boolean waiting() { return waiting; }

    void start() {
        if (on) return;
        on = true;
        ear = new Ear();
        talk = new Talk();
        route = new Route(Recognizer.installed(c, Parts.GOOGLE), Recognizer.installed(c, Parts.DEVICE));
        rest = new Rest();
        mute = new Mute();
        phone = new PhoneSound();
        meter = new PhoneMeter();
        reopenAt = 0;
        event("on");
        records(audio.getActiveRecordingConfigurations());
        audio.registerAudioRecordingCallback(records, ui);
        tick();
    }

    /** 끈다. 아직 보내지 않은 말은 버린다. */
    void stop() {
        if (!on) return;
        close();
        on = waiting = false;
        endTurn();
        says.clear();
        ui.removeCallbacksAndMessages(null);
        audio.unregisterAudioRecordingCallback(records);
        google.destroy();
        device.destroy();
        meter.close();
        event("off");
    }

    private void records(List<AudioRecordingConfiguration> all) {
        others = silenced = false;
        for (AudioRecordingConfiguration r : all) {
            int id = r.getClientAudioSessionId();
            if (!mine.contains(id)) others = true;
            else if (sound != null && sound.session() == id) silenced = r.isClientSilenced();
        }
    }

    private void open() {
        try {
            Sound s = Parts.sound();
            sound = s;
            mine.add(s.session());
            silenced = false;
            event("open");
            new Thread(() -> pump(s), "듣기").start();
        } catch (RuntimeException e) {
            event("open-failed " + e.getClass().getSimpleName());
            reopenAt = now() + REOPEN_MS;
            host.note("마이크를 열지 못했습니다");
        }
    }

    private void pump(Sound s) {
        for (boolean more = true; more; ) {
            byte[] b = new byte[Sound.BEAT];
            more = s.read(b);
            byte[] pcm = more ? b : null;
            ui.post(() -> {
                if (s != sound) return;
                if (pcm == null) {
                    event("read-failed");
                    reopenAt = now() + REOPEN_MS;
                    close();
                    host.changed();
                } else {
                    beat(pcm);
                }
            });
        }
        s.release();
    }

    /** 녹음기를 닫고 듣던 말을 버린다. 다 들은 말은 계속 인식한다. */
    private void close() {
        if (sound == null) return;
        Sound s = sound;
        sound = null;
        s.stop();
        event("close");
        dropCurrent();
        ear.reset();
        ui.postDelayed(tick, BEAT_MS);
    }

    private void dropCurrent() {
        if (!ear.speaking()) return;
        Say s = ear.say();
        if (says.peek() == s) {
            endTurn();
            talk.partial("");
        }
        says.remove(s);
    }

    // ---- 0.1초마다

    /** 녹음기가 닫혀 있는 동안 녹음 대신 시간을 잰다. */
    private void tick() {
        ui.removeCallbacks(tick);
        if (!on) return;
        if (sound == null) beat(null);
        if (!on || sound != null) return;
        boolean slow = rest.why() == Rest.Why.SCREEN && says.isEmpty() && talk.line().isEmpty();
        ui.postDelayed(tick, slow ? SLOW_MS : BEAT_MS);
    }

    /** @param pcm 0.1초의 소리. 녹음기가 닫혀 있으면 null */
    private void beat(byte[] pcm) {
        boolean loud = PhoneSound.loud(meter.read()) && !privately();
        phone.beat(loud);
        look();
        if (!on) return;
        if (pcm != null && sound != null) hear(pcm, loud || buzz.on(now()));       // 진동 소리로는 말을 시작하지 않는다
        else talk.beat(false);
        next();
        if (!talk.hurrying()) hurried = null;
        if (talk.ready(hurried == null ? !says.isEmpty() : says.contains(hurried)) && host.free()) {
            String text = talk.take();
            event("send chars=" + text.length());
            host.send(text);
        }
    }

    /** 폰 소리가 이어폰으로만 나가서 마이크에 들어오지 않는지 */
    private boolean privately() {
        List<AudioDeviceInfo> out = audio.getAudioDevicesForAttributes(
                new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
        for (AudioDeviceInfo d : out) {
            switch (d.getType()) {
                case AudioDeviceInfo.TYPE_WIRED_HEADSET:
                case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
                case AudioDeviceInfo.TYPE_USB_HEADSET:
                case AudioDeviceInfo.TYPE_BLE_HEADSET:
                    break;
                default:
                    return false;
            }
        }
        return !out.isEmpty();
    }

    /** 쉴 까닭이 생겼거나 사라졌는지 본다. 화면이 꺼지면 다음 토막을 기다리지 않고 바로 부른다. */
    void look() {
        if (!on) return;
        if (rest.over(now())) {
            event("30min");
            stop();
            host.ended();
            return;
        }
        EnumSet<Rest.Why> all = EnumSet.noneOf(Rest.Why.class);
        all.addAll(host.rests());
        if (lock.isKeyguardLocked()) all.add(Rest.Why.SCREEN);
        if (audio.getMode() != AudioManager.MODE_NORMAL) all.add(Rest.Why.CALL);
        if (others) all.add(Rest.Why.OTHER);
        if (phone.rest()) all.add(Rest.Why.SOUND);
        Rest.Why before = rest.why();
        boolean changed = rest.see(all, now());
        Rest.Why why = rest.why();
        if (why != null) close();
        if (changed) {
            event(why == null ? "listen" : "rest " + why);
            if (before == Rest.Why.CARD) talk.again();      // 카드에 가려져 있던 말을 보고 버릴 시간을 준다
            if (why != null && !why.note.isEmpty() && !waiting) host.note(why.note);
        }
        if (why == null && sound == null && now() >= reopenAt) {
            open();
            changed = true;
        }
        if (changed) host.changed();
    }

    /** 우리 알림이 진동한다. */
    void buzz() { buzz.start(now()); }

    /** 화면이 켜졌거나 꺼졌거나 잠금이 풀렸다. */
    void wake() {
        look();
        tick();
    }

    private void hear(byte[] pcm, boolean loud) {
        int rms = Ear.rms(pcm, pcm.length);
        if (mute.beat(rms, silenced)) {
            event("mute");
            host.note("마이크가 꺼져 있습니다");
        }
        Ear.Did did = ear.beat(pcm, rms, loud);
        talk.beat(ear.voice());
        if (did == Ear.Did.START) {
            event("start rms=" + rms + " line=" + ear.line());
            saying = ear.say();
            says.add(saying);
            host.changed();
        } else if (did != Ear.Did.NOTHING) {
            boolean live = feeding && says.peek() == saying && Route.live(to);
            if (live) recognizer().add(pcm);
            if (did == Ear.Did.MORE) return;
            event("end beats=" + saying.pcm().size());
            if (live) recognizer().end(GOOGLE_MS);
            host.changed();
        }
    }

    // ---- 인식

    private Recognizer recognizer() { return to == Route.To.GOOGLE ? google : device; }

    /** 맨 앞의 말을 아직 넣지 않았으면 넣는다. */
    private void next() {
        Say s = says.peek();
        if (s == null || feeding) return;
        if (to == null) to = route.next(s);
        if (to == Route.To.NONE) {
            giveUp(s);
            next();
            return;
        }
        if (!Route.live(to) && !s.ended()) return;
        feeding = true;
        fedAt = now();
        recognizer().start(new Recognizer.Got() {
            @Override public void text(String text) {
                if (!s.heard(text) || waiting) return;
                talk.partial(s.text());
                host.changed();
            }

            @Override public void done(int error) { turned(s, error); }
        });
        for (byte[] b : s.pcm()) recognizer().add(b);
        if (s.ended()) recognizer().end(Route.live(to) ? GOOGLE_MS : DEVICE_MS);
    }

    private void turned(Say s, int error) {
        event(to.name().toLowerCase(Locale.ROOT) + " ms=" + (now() - fedAt) + " error=" + error + " chars=" + s.text().length());
        feeding = false;
        to = null;
        if (error == 0 && s.ended() && !s.text().isEmpty()) {
            says.remove();
            understood(s);
        } else {                                    // 말이 끝나기 전에 닫힌 인식의 글은 잘려 있다
            route.failed(s, Math.max(0, error));
            s.restart();
        }
        if (route.usable()) {
            next();
            host.changed();
        } else {
            stop();
            host.note(NO_RECOGNIZER);
            host.ended();
        }
    }

    private void understood(Say s) {
        String text = s.text();
        MicWord mic = MicWord.of(text, waiting);
        if (waiting && mic != MicWord.ON) return;
        if (mic != MicWord.NONE) {
            talk.partial("");
            boolean before = waiting;
            waiting = mic == MicWord.OFF;
            event(waiting ? "wait" : "mic-on");
            if (waiting && !talk.line().isEmpty()) {        // 끄라는 말 앞에 시킨 말은 바로 보낸다
                hurried = s;
                talk.hurry();
            }
            if (waiting != before) host.turned(waiting);
            else host.note("이미 듣고 있습니다");
        } else if (StopWord.only(text)) {
            event("stop");
            talk.drop();
            host.stopBySpeech();
        } else {
            talk.said(text);
        }
    }

    private void giveUp(Say s) {
        says.remove();
        to = null;
        talk.partial("");
        if (!s.any()) ear.unheard(s);
        else if (!waiting) host.note("잘 못 들었습니다. 다시 말해 주세요");
    }

    private void endTurn() {
        if (feeding) recognizer().cancel();
        feeding = false;
        to = null;
    }

    /** 듣고 있거나 보내려던 말을 버린다. */
    void drop() {
        if (!on) return;
        event("drop");
        ear.cut();
        endTurn();
        says.clear();
        talk.drop();
        host.changed();
    }

    /** 듣던 말을 끝맺고, 1.5초를 기다리지 않고 알아듣는 대로 보낸다. */
    void sendNow() {
        if (!on || !taking()) return;
        event("now");
        if (ear.speaking()) {
            boolean live = feeding && says.peek() == ear.say() && Route.live(to);
            ear.end();
            if (live) recognizer().end(GOOGLE_MS);
        }
        hurried = says.peekLast();
        talk.hurry();
        host.changed();
    }

    // ---- 보이는 것

    /** 듣는 중인 글 한 줄 */
    String line() { return on ? talk.line() : ""; }

    Look face() {
        if (!on) return Look.OFF;
        if (sound == null) return Look.RESTING;
        if (waiting) return Look.WAITING;
        return ear.speaking() ? Look.SPEAKING : Look.HEARING;
    }

    /** 말을 받는 중이거나 받은 말을 아직 보내지 않았는지 */
    boolean taking() { return on && (!waiting && (ear.speaking() || !says.isEmpty()) || !talk.line().isEmpty()); }

    /** 최근 사건. 들은 글은 넣지 않고 글자 수만 넣는다. */
    private void event(String s) { trail.add(LocalTime.now().truncatedTo(ChronoUnit.SECONDS) + " " + s); }

    /** 점검용: 쉬는 까닭 */
    String resting() { return on && rest.why() != null ? rest.why().name() : "none"; }

    /** 점검용: 폰 소리 측정값. 꺼져 있으면 빈 글 */
    String phoneSound() { return on ? meter.say() : ""; }

    String events() { return String.join("; ", trail.all()); }
}

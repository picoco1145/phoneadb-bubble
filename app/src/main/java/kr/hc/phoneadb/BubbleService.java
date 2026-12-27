package kr.hc.phoneadb;

import android.Manifest;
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
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.drawable.Icon;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.service.notification.StatusBarNotification;
import android.widget.Toast;

import kr.hc.phoneadb.core.AllowText;
import kr.hc.phoneadb.core.AnswerNote;
import kr.hc.phoneadb.core.Asked;
import kr.hc.phoneadb.core.BadReply;
import kr.hc.phoneadb.core.Buzz;
import kr.hc.phoneadb.core.Fold;
import kr.hc.phoneadb.core.Json;
import kr.hc.phoneadb.core.KeyGate;
import kr.hc.phoneadb.core.Link;
import kr.hc.phoneadb.core.Net;
import kr.hc.phoneadb.core.Notice;
import kr.hc.phoneadb.core.Outbox;
import kr.hc.phoneadb.core.Pace;
import kr.hc.phoneadb.core.PhoneState;
import kr.hc.phoneadb.core.Rest;
import kr.hc.phoneadb.core.Screen;
import kr.hc.phoneadb.core.Tries;

import java.io.IOException;
import java.util.Base64;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** 말풍선을 띄워 두고 서버와 이야기한다. 필드는 모두 메인 스레드에서만 만진다. */
public final class BubbleService extends Service implements Overlay.Actions, Hearing.Host {
    private static final String OFF = "off", HUSH = "hush", SHOW = "show", CHANNEL = "bubble", NEWS = "news";
    /** 시킨 일이 어떻게 됐는지 알리는 알림의 번호. 말풍선이 켜져 있다는 알림은 1이다. */
    private static final int NEWS_ID = 2;
    private static final long JUST_SENT_MS = 30_000, GO_HOME_MS = 10_000, NOTE_MS = 3000, FOLD_CHECK_MS = 500, AWAKE_MS = 600_000;

    /** 켜져 있는 서비스. 같은 프로세스의 화면들이 쓴다. */
    static BubbleService me;

    final Link link = new Link();
    final KeyGate key = new KeyGate();
    PhoneState state;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Net net = new Net(BuildConfig.SERVER);
    private final String device = AllowText.device(Build.MODEL);
    private final Runnable read = this::read, send = this::send, settle = this::settle, render = this::render;
    private final Runnable unnote = () -> {
        note = "";
        render();
    };
    private final Fold fold = new Fold();
    private final Asked asked = new Asked();
    private SharedPreferences prefs;
    private Outbox outbox;
    private Notice notice;
    /** 지금 띄워 둔 알림 */
    private Notice.Kind posted;
    /** 시킨 일을 기다리는 동안 화면이 꺼져도 폰이 잠들지 않게 한다. */
    private PowerManager.WakeLock awake;
    private Overlay overlay;
    private Hearing hearing;
    /** 3초 동안 보일 안내 */
    private String note = "";
    /** 확인 카드나 보내지 못한 요청 카드가 떠 있는지 */
    private boolean card;
    /** 요청을 전달하자마자 중단도 보내야 하는지 */
    private boolean stopNext;
    private boolean reading, screenOn, hidden;
    private long sentAt = -JUST_SENT_MS;
    /** 요청을 보낸 횟수. 중단을 다시 보내는 동안 새 요청이 나갔는지 본다. */
    private volatile int asks;
    private String seenConfirm = "";

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            screenOn = !Intent.ACTION_SCREEN_OFF.equals(i.getAction());
            stayAwake(true);
            hearing.wake();
            read();
        }
    };

    static void start(Context c) {
        Ui.prefs(c).edit().putBoolean("on", true).apply();
        c.startForegroundService(new Intent(c, BubbleService.class));
    }

    static void turnOff(Context c) {
        Ui.prefs(c).edit().putBoolean("on", false).apply();
        c.stopService(new Intent(c, BubbleService.class));
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        front(false, false);
        if (!Settings.canDrawOverlays(this)) return;       // onStartCommand 에서 멈춘다
        prefs = Ui.prefs(this);
        outbox = Outbox.load(prefs.getString("outbox", ""));
        PowerManager power = getSystemService(PowerManager.class);
        screenOn = power.isInteractive();
        awake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "phoneadb:wait");
        awake.setReferenceCounted(false);
        posted = left();
        notice = new Notice(posted);
        overlay = new Overlay(this, this);
        hearing = new Hearing(this, this);
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_SCREEN_OFF);
        f.addAction(Intent.ACTION_USER_PRESENT);
        registerReceiver(screen, f);
        me = this;
        render();
        read();
    }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && OFF.equals(i.getAction())) turnOff(this);
        if (i != null && HUSH.equals(i.getAction()) && overlay != null) hush();
        if (i != null && SHOW.equals(i.getAction()) && overlay != null) {
            if (posted == Notice.Kind.DONE) prefs.edit().remove("closed").apply();      // 일이 끝나기 전에 닫은 답도 보여 준다
            unfold();
        }
        if (overlay == null) stopSelf();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        me = null;
        ui.removeCallbacksAndMessages(null);
        if (overlay != null) {
            unregisterReceiver(screen);
            hearing.stop();
            overlay.remove();
            awake.release();
        }
        getSystemService(NotificationManager.class).cancel(NEWS_ID);
        pool.shutdown();
        super.onDestroy();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (overlay == null) return;
        overlay.turned();
        render();
    }

    /** 전경 서비스로 있는다. 마이크 종류는 듣기를 켠 동안과 인식기를 점검하는 동안에만 더한다. */
    private void front(boolean mic, boolean hearing) {
        int kinds = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        if (mic) kinds |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
        // 종류를 적지 않으면 매니페스트의 모든 종류로 본다. API 34 부터는 화면 뒤에서 그렇게 시작할 수 없다.
        if (kinds == 0) startForeground(1, notification(false));
        else startForeground(1, notification(hearing), kinds);
    }

    private Notification notification(boolean hearing) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel(CHANNEL, "말풍선 켜짐", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(hearing ? R.drawable.hear : R.drawable.talk)
                .setColor(Ui.BLUE)
                .setContentTitle(hearing ? this.hearing.waiting() ? "“마이크 켜”라는 말을 기다립니다" : "폰adb가 계속 듣고 있습니다" : "폰adb 말풍선이 켜져 있습니다")
                .setContentIntent(open)
                .setOngoing(true);
        if (hearing) b.addAction(action("듣기 끄기", HUSH));
        return b.addAction(action("말풍선 끄기", OFF)).build();
    }

    private Notification.Action action(String name, String what) {
        return new Notification.Action.Builder(Icon.createWithResource(this, R.drawable.talk), name, self(what)).build();
    }

    private PendingIntent self(String what) {
        return PendingIntent.getService(this, 0, new Intent(this, BubbleService.class).setAction(what), PendingIntent.FLAG_IMMUTABLE);
    }

    private static long now() { return SystemClock.elapsedRealtime(); }

    private void background(Runnable r) {
        if (!pool.isShutdown()) pool.execute(r);
    }

    /** 백그라운드에서 얻은 결과를 메인 스레드로 넘긴다. 그사이 서비스가 꺼졌으면 버린다. */
    private void back(Runnable r) {
        ui.post(() -> {
            if (me == this) r.run();
        });
    }

    // ---- 시킨 일이 어떻게 됐는지 알리기

    /** 다른 앱과 연결된 PC 도 알림을 읽을 수 있으므로 답과 허락할 내용은 적지 않는다. */
    private void post(Notice.Kind kind) {
        String title, text;
        switch (kind) {
            case DONE:
                title = "폰adb 작업이 끝났습니다";
                text = "누르면 답을 보여 드립니다";
                break;
            case CONFIRM:
                title = "폰adb가 허락을 기다립니다";
                text = "2분 안에 말풍선의 카드에서 답해 주세요";
                break;
            default:
                title = "폰adb가 답 없이 멈췄습니다";
                text = "미러에서 폰adb 창을 확인해 주세요";
                break;
        }
        NotificationChannel ch = new NotificationChannel(NEWS, "작업 완료와 확인 요청", NotificationManager.IMPORTANCE_DEFAULT);
        ch.setSound(null, null);
        ch.setVibrationPattern(Buzz.pattern());
        ch.setLockscreenVisibility(Notification.VISIBILITY_PUBLIC);
        NotificationManager all = getSystemService(NotificationManager.class);
        all.createNotificationChannel(ch);
        Bundle memo = new Bundle();
        memo.putString(NEWS, kind.name());
        all.notify(NEWS_ID, new Notification.Builder(this, NEWS)
                .setSmallIcon(R.drawable.talk)
                .setColor(Ui.BLUE)
                .setContentTitle(title)
                .setContentText(text)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(self(SHOW))
                .setAutoCancel(true)
                .addExtras(memo)
                .build());
        posted = kind;
        hearing.buzz();
    }

    /** 앱이 죽었다가 다시 떴을 때 남아 있는 알림 */
    private Notice.Kind left() {
        for (StatusBarNotification n : getSystemService(NotificationManager.class).getActiveNotifications()) {
            if (n.getId() == NEWS_ID) return Notice.Kind.valueOf(n.getNotification().extras.getString(NEWS));
        }
        return Notice.Kind.NONE;
    }

    /** 더 둘 까닭이 없는 알림을 지운다. */
    private void sweep() {
        if (posted == Notice.Kind.NONE || notice.up() != Notice.Kind.NONE) return;
        getSystemService(NotificationManager.class).cancel(NEWS_ID);
        posted = Notice.Kind.NONE;
    }

    private void seen() {
        notice.clear();
        sweep();
    }

    /** @param again 상태를 읽었거나 화면이 막 꺼졌으면 true. 읽지 못했으면 다시 잡지 않아 저절로 풀리게 한다. */
    private void stayAwake(boolean again) {
        if (screenOn || notice.waits(now()) != Notice.Wait.YES) awake.release();
        else if (again) awake.acquire(AWAKE_MS);
    }

    // ---- 상태 읽기

    private boolean justSent() { return now() - sentAt < JUST_SENT_MS; }

    private boolean sending() { return !outbox.empty() && !outbox.failed(); }

    private boolean busy() {
        return justSent() || sending()
                || state != null && (state.working || state.confirm != null || state.bot.equals("blocked"));
    }

    private void read() {
        ui.removeCallbacks(read);
        if (reading) return;
        reading = true;
        long started = now();
        background(() -> {
            PhoneState s = null;
            try {
                Net.Reply r = net.get("/api/phone/state");
                if (r.code == 200) s = PhoneState.parse(r.body);
            } catch (IOException | BadReply e) {
                s = null;
            }
            PhoneState got = s;
            back(() -> took(got, started));
        });
    }

    private void took(PhoneState s, long started) {
        reading = false;
        if (s == null) {
            link.fail();
        } else {
            link.good();
            // 요청을 전달하기 전에 읽기 시작한 상태는 앞 요청의 것이므로 쓰지 않는다.
            if (started >= sentAt) {
                state = s;
                if (s.working || s.result != null) sentAt = Math.min(sentAt, now() - JUST_SENT_MS);
                Notice.Kind news = notice.see(s, now(), sending());
                if (news != Notice.Kind.NONE) post(news);
                sweep();
                asked.see(busy());
            }
            boolean fresh = s.confirm != null && !s.confirm.id.equals(seenConfirm);
            if (fresh) seenConfirm = s.confirm.id;
            if (fresh && !key.busy() || key.due(now())) checkKey();
        }
        stayAwake(s != null);
        render();
        long wait = Pace.next(busy(), notice.waits(now()), screenOn, link.fails());
        if (wait >= 0) ui.postDelayed(read, wait);
    }

    private void render() {
        if (!Settings.canDrawOverlays(this)) {             // 켜져 있는 동안 권한이 꺼졌다. 창을 더 띄우면 앱이 죽는다.
            stopSelf();
            return;
        }
        ui.removeCallbacks(render);
        fold.due(now());
        PhoneState.Confirm c = state == null ? null : state.confirm;
        String result = state == null || state.result == null ? "" : state.result.id;
        Screen s = Screen.of(state, link.down(), outbox, prefs.getString("answered", ""), prefs.getString("closed", ""), justSent(),
                hearing.line(), note, fold.folded(result));
        card = s.kind == Screen.Kind.CONFIRM || s.kind == Screen.Kind.UNSENT;
        if (s.kind == Screen.Kind.RESULT && screenOn && !hidden) {
            fold.shown(result, s.text, now());
            ui.postDelayed(render, FOLD_CHECK_MS);
        } else {
            fold.away();
        }
        overlay.face(hearing.face(), hearing.on() && !link.down() && (hearing.taking() || sending() || justSent()
                || state != null && state.working));
        overlay.show(s, s.doing ? asked.text() : "", c, c == null ? null : block(c), link.down());
    }

    /** 화면이 열려 있는 동안 말풍선이 그 위를 가리지 않게 한다. */
    void hide(boolean hidden) {
        this.hidden = hidden;
        overlay.hide(hidden);
        hearing.look();
        render();
    }

    // ---- 요청

    /** 앞 요청이 아직 남아 있으면 받지 않는다. */
    boolean request(String text, boolean voice) {
        if (!outbox.put(text, voice, UUID.randomUUID().toString(), now())) return false;
        if (state != null && state.result != null) prefs.edit().putString("closed", state.result.id).apply();
        seen();
        keep();
        send();
        return true;
    }

    private void keep() {
        prefs.edit().putString("outbox", outbox.save()).commit();      // 앱이 죽어도 요청을 잃지 않는다
        render();
    }

    private void send() {
        ui.removeCallbacks(send);
        if (!outbox.begin(now())) return;
        asks++;
        asked.sent(outbox.text(), justSent() || state != null && state.working);
        render();
        String json = outbox.json();
        background(() -> {
            Net.Reply r = null;
            try {
                r = net.post("/api/phone/request", json);
            } catch (IOException e) {
                r = null;
            }
            Net.Reply got = r;
            back(() -> {
                if (got == null) outbox.lost(now());
                else outbox.reply(got.code, got.body, now());
                if (outbox.empty()) {
                    sentAt = now();
                    notice.sent(sentAt);
                    sweep();
                    stayAwake(true);
                } else if (!outbox.failed()) ui.postDelayed(send, Outbox.RETRY_MS);
                if (!sending() && stopNext) {
                    stopNext = false;
                    if (outbox.empty()) stop();
                }
                keep();
                read();
            });
        });
    }

    @Override public void resend() {
        outbox.retry(now());
        keep();
        send();
    }

    @Override public void discard() {
        outbox.discard();
        keep();
    }

    /** 띠에 놓아 끈다. 봇이 하던 일은 그대로 둔다. */
    @Override public void off() {
        toast(sending() ? "말풍선을 껐습니다. 보내던 요청은 전달되지 않았을 수 있습니다"
                : busy() ? "말풍선을 껐습니다. 시킨 일은 계속되지만 끝나도 알리지 않습니다"
                : "말풍선을 껐습니다. 다시 켜려면 '폰adb 말풍선' 앱을 여세요");
        turnOff(this);
    }

    // ---- 중단과 답

    @Override public void stop() {
        toast("중단을 보냅니다.");
        int mine = asks;
        post("/api/phone/stop", "{}", () -> asks == mine, t -> {
            if (asks != mine) return;
            if (t.reply == null || !t.reply.ok()) toast("중단을 보내지 못했습니다. 다시 눌러 주세요.");
            else sentAt = now() - JUST_SENT_MS;
        });
    }

    /** 여러 번 보내도 결과가 같은 요청만 쓴다. 답을 못 받으면 세 번까지 보낸다. */
    private void post(String path, String json, BooleanSupplier still, Consumer<Tries> done) {
        background(() -> {
            Tries got = Tries.run(() -> net.post(path, json), still, 1000);
            back(() -> {
                done.accept(got);
                render();
                read();
            });
        });
    }

    @Override public void answer(PhoneState.Confirm c, boolean allow) {
        if (!allow) {
            tell(c, Json.object("id", c.id, "allow", false));
        } else if (block(c) == null) {
            startActivity(new Intent(this, ConfirmActivity.class).putExtra("id", c.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }
    }

    /** 지문으로 만든 서명과 함께 허용을 보낸다. */
    void allow(PhoneState.Confirm c, byte[] sig) {
        tell(c, Json.object("id", c.id, "allow", true, "sig", Base64.getEncoder().encodeToString(sig)));
    }

    private void tell(PhoneState.Confirm c, String json) {
        prefs.edit().putString("answered", c.id).apply();
        render();
        post("/api/phone/answer", json, () -> true, t -> {
            String note = AnswerNote.of(t.reply, t.lost);
            if (note == null) return;
            if (t.reply == null || t.reply.code != 409) prefs.edit().remove("answered").apply();        // 카드를 다시 보여 준다
            toast(note);
        });
    }

    @Override public void closeResult() {
        seen();
        if (state != null && state.result != null) prefs.edit().putString("closed", state.result.id).apply();
        render();
    }

    @Override public void unfold() {
        fold.unfold();
        seen();
        render();
    }

    @Override public void touched() {
        fold.touch(now());
        seen();
    }

    @Override public void open() {
        startActivity(new Intent(this, InputActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    // ---- 계속 듣기

    @Override public void listen() {
        if (hearing.on()) hush();
        else if (!Hearing.possible(this)) note(Hearing.NO_RECOGNIZER);
        else if (!hear()) startActivity(new Intent(this, MicActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    /** 듣기를 켠다. 권한이 없거나 지금 자리에서는 마이크를 켤 수 없으면 false */
    boolean hear() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return false;
        try {
            front(true, true);
        } catch (SecurityException e) {
            return false;
        }
        note("듣고 있습니다. 다시 누르면 끕니다");
        hearing.start();
        return true;
    }

    /**
     * 인식기를 점검하는 동안 마이크 자격을 갖춘다. 녹음은 하지 않는다. 자격이 없으면 구글 인식기가 권한 오류(9)로 거절한다.
     * @return 지금 자리에서 자격을 얻을 수 없으면 false
     */
    boolean checking(boolean on) {
        if (hearing.on()) return true;              // 점검하는 사이에 듣기를 켰으면 그 자격을 그대로 둔다
        try {
            front(on, false);
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    private void hush() {
        hearing.stop();
        ended();
    }

    @Override public void ended() {
        front(false, false);
        render();
    }

    @Override public Set<Rest.Why> rests() {
        EnumSet<Rest.Why> all = EnumSet.noneOf(Rest.Why.class);
        if (card) all.add(Rest.Why.CARD);
        if (hidden) all.add(Rest.Why.WINDOW);
        if (!screenOn) all.add(Rest.Why.SCREEN);
        if (link.down()) all.add(Rest.Why.OFFLINE);
        return all;
    }

    /** 확인 카드가 떠 있을 때 보내면 기다리던 확인이 중단되므로, 카드가 닫힐 때까지 들고 있는다. */
    @Override public boolean free() { return outbox.empty() && !card; }

    @Override public void send(String text) { request(text, true); }

    @Override public void stopBySpeech() {
        if (sending()) stopNext = true;             // 중단이 요청보다 먼저 닿으면 요청이 그대로 시작된다
        else if (busy()) stop();
        else note("멈출 일이 없습니다");
    }

    @Override public void turned(boolean waiting) {
        // 화면 뒤에서 마이크 종류로 startForeground 를 다시 부르면 거절될 수 있으므로 알림만 바꾼다.
        getSystemService(NotificationManager.class).notify(1, notification(true));
        note(waiting ? "“마이크 켜”라고 하면 듣습니다" : "듣고 있습니다. 다시 누르면 끕니다");
    }

    @Override public void note(String text) {
        note = text;
        ui.removeCallbacks(unnote);
        ui.postDelayed(unnote, NOTE_MS);
        render();
    }

    @Override public void changed() { render(); }

    @Override public void drop() { hearing.drop(); }

    @Override public void sendNow() { hearing.sendNow(); }

    Hearing hearing() { return hearing; }

    // ---- 지문 열쇠

    String allowText(PhoneState.Confirm c) { return AllowText.build(device, c.id, c.risk, c.what); }

    /** 허용할 수 없는 이유. 허용할 수 있으면 null */
    private String block(PhoneState.Confirm c) {
        if (!c.device.equals(device)) return "다른 기기의 확인이라서 여기서는 거부만 할 수 있습니다.";
        if (key.block != null) return key.block;
        if (!c.finger) return "서버에 지문 열쇠가 등록되어 있지 않습니다.";
        try {
            allowText(c);
            return null;
        } catch (IllegalArgumentException e) {
            return "내용에 보이지 않는 문자가 있어 허용할 수 없습니다.";
        }
    }

    void keyBroken(String why) {
        key.block = why;
        render();
    }

    /** 열쇠가 살아 있는지 보고 서버에 알린다. 같은 열쇠를 여러 번 알려도 된다. */
    private void checkKey() {
        key.begin(now());
        background(() -> {
            String why = null, name = "";
            boolean lost = false;
            try {
                if (device.isEmpty()) throw new Keys.Blocked("이 기기는 서버가 모르는 기기입니다.");
                byte[] der = Keys.publicKey(this);
                name = AllowText.keyName(der);
                Net.Reply r = net.post("/api/phone/key",
                        Json.object("device", device, "pub", Base64.getEncoder().encodeToString(der)));
                if (r.code == 404) why = "서버가 아직 지문 확인을 지원하지 않습니다.";
                else if (!r.ok()) {
                    lost = r.code >= 500;
                    why = "지문 열쇠를 등록하지 못했습니다. " + r.error();
                } else if (!name.equals(r.field("name"))) why = "서버에 등록된 열쇠가 이 기기의 것과 다릅니다.";
            } catch (Keys.Blocked e) {
                why = e.getMessage();
            } catch (IOException e) {
                lost = true;
                why = "맥에 연결되지 않아 지문 열쇠를 등록하지 못했습니다.";
            }
            String block = why, got = name;
            boolean unsure = lost;
            back(() -> {
                key.done(block, got, unsure);
                render();
                read();
            });
        });
    }

    // ---- 비키기

    /** 봇이 누를 자리를 비운다. 답은 "ok", "input-open", "stuck" 가운데 하나다. */
    void avoid(int x, int y, Consumer<String> done) {
        if (hidden) {
            done.accept("input-open");
            return;
        }
        ui.removeCallbacks(settle);
        ui.postDelayed(settle, GO_HOME_MS);
        overlay.avoid(x, y, ok -> done.accept(ok ? "ok" : "stuck"));
    }

    /** 일이 끝나고 한동안 비키라는 말이 없으면 사용자가 둔 자리로 돌아간다. */
    private void settle() {
        if (busy()) ui.postDelayed(settle, GO_HOME_MS);
        else overlay.goHome();
    }
}

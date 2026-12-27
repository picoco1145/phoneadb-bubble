package kr.hc.phoneadb;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.IOException;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import kr.hc.phoneadb.core.BadReply;
import kr.hc.phoneadb.core.Chat;
import kr.hc.phoneadb.core.History;
import kr.hc.phoneadb.core.Net;
import kr.hc.phoneadb.core.PhoneState;
import kr.hc.phoneadb.core.Watch;

/** 폰adb 봇과 나눈 지난 대화의 목록. 서버에서 읽기만 하고 폰에는 저장하지 않는다. */
final class ChatView extends ScrollView {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Net net = new Net(BuildConfig.SERVER);
    private final Chat chat = new Chat();
    private final Watch watch = new Watch();
    private final LinearLayout list;
    private final TextView note;
    private final Button older;
    /** 목록에 그려 둔 줄. list 의 자식과 차례가 같다. */
    private List<Chat.Row> shown = List.of();
    /** 단추를 누르면 읽을 자리. 읽지 못했으면 그 자리를 다시 읽는다. null 이면 처음부터 새로 채운다. */
    private History.Item next;
    /** 읽을 때마다 늘어난다. 앞서 보낸 읽기의 늦은 답을 버리는 데 쓴다. */
    private int turn;
    /** 안내를 띄우고 읽는 중 / 화면을 그대로 두고 조용히 읽는 중 */
    private boolean loading, quiet;
    /** 다음에 자리를 잡은 뒤 굴릴 일. 그리기 전에 하므로 화면이 튀지 않는다. */
    private Runnable settle;

    ChatView(Context c) {
        super(c);
        int pad = Ui.dp(c, 14);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        note = Ui.text(c, "", 15, Ui.SOFT);
        note.setGravity(Gravity.CENTER);
        older = Ui.button(c, "", false, v -> load(next, false));
        list = new LinearLayout(c);
        list.setOrientation(LinearLayout.VERTICAL);
        box.addView(note, new LinearLayout.LayoutParams(-1, -2));
        box.addView(older, new LinearLayout.LayoutParams(-1, -2));
        box.addView(list, new LinearLayout.LayoutParams(-1, -2));
        addView(box);
    }

    /** 화면이 열렸다. 가장 최근 대화로 새로 채운다. */
    void start(PhoneState s) {
        watch.begin(s);
        load(null, false);
    }

    /** 화면이 닫혔다. 늦게 오는 답을 버린다. */
    void stop() {
        turn++;
        loading = quiet = false;
    }

    /** 말풍선이 읽은 상태가 바뀌었으면 최근 대화를 조용히 다시 읽는다. */
    void look(PhoneState s) {
        if (loading || quiet || !watch.due(s, SystemClock.elapsedRealtime())) return;
        watch.begin(s);
        load(null, true);
    }

    /** before 보다 앞의 대화를 읽는다. null 이면 가장 최근 대화를 읽는다. */
    private void load(History.Item before, boolean silent) {
        int mine = ++turn;
        if (quiet) watch.begin(null);                        // 조용히 읽던 답을 버리므로 나중에 다시 읽는다
        loading = !silent;
        quiet = silent;
        if (!silent) {
            next = before;
            if (before == null) say("불러오는 중입니다.", null);
            else {                                           // 단추의 자리를 그대로 두어 보던 말이 밀리지 않게 한다
                older.setText("불러오는 중입니다.");
                Ui.look(older, false, false);
            }
        }
        new Thread(() -> {
            History got = null;
            String why = null;
            try {
                Net.Reply r = net.get(History.path(before));
                if (r.ok()) got = History.parse(r.body);
                else why = r.error();
            } catch (IOException e) {
                why = "맥에 연결하지 못했습니다. Tailscale이 켜져 있는지 확인해 주세요.";
            } catch (BadReply e) {
                why = "서버의 답을 읽지 못했습니다.";
            }
            History h = got;
            String error = why;
            ui.post(() -> {
                if (mine != turn) return;
                loading = quiet = false;
                if (h != null) {
                    show(h, before != null, silent);
                    return;
                }
                if (before == null) watch.failed(SystemClock.elapsedRealtime());
                if (silent) return;
                say(error, "다시 불러오기");
                after(() -> scrollTo(0, 0));                 // 안내가 맨 위에 있다
            });
        }, "history").start();
    }

    private void say(String text, String button) {
        note.setText(text);
        note.setVisibility(text == null ? View.GONE : View.VISIBLE);
        older.setText(button);
        Ui.look(older, false, true);
        older.setVisibility(button == null ? View.GONE : View.VISIBLE);
    }

    private void show(History h, boolean before, boolean silent) {
        Runnable place = keep(silent);
        if (before) chat.older(h);
        else if (silent && chat.first() != null) {
            boolean failed = next == null;                   // 다시 열 때 읽지 못해 안내를 띄우고 있었다
            if (!chat.latest(h) && !failed) return;
            if (failed && getScrollY() == 0) place = this::bottom; // 안내만 보고 있었으면 새로 연 것처럼 보여 준다
        } else {
            chat.fresh(h);
            place = this::bottom;
        }
        next = chat.first();
        say(next == null ? "아직 나눈 대화가 없습니다." : chat.more() ? null : "여기가 처음입니다.", chat.more() ? "이전 대화 더 보기" : null);
        redraw();
        after(place);
    }

    /** 앞뒤로 같은 줄은 그대로 두고 바뀐 줄만 다시 그린다. 골라 둔 글이 풀리지 않는다. */
    private void redraw() {
        ZoneId zone = ZoneId.systemDefault();
        List<Chat.Row> now = chat.rows(zone);
        int head = Chat.head(shown, now), tail = Chat.tail(shown, now);
        list.removeViews(head, shown.size() - head - tail);
        for (int i = head; i < now.size() - tail; i++) list.addView(line(now.get(i), zone), i);
        shown = now;
    }

    private void after(Runnable place) {
        settle = place;
        requestLayout();
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        super.onLayout(changed, l, t, r, b);
        Runnable place = settle;
        settle = null;
        if (place == null) return;
        place.run();
        fling(0);                                            // 굴러가던 중이면 멈춘다. 두면 옛 자리로 되돌아간다
    }

    private void bottom() { scrollTo(0, getChildAt(0).getHeight()); }

    /** 줄을 바꾼 뒤 지금 보던 자리로 돌아가는 일. follow 면 맨 아래를 보고 있었을 때 새 맨 아래로 간다. */
    private Runnable keep(boolean follow) {
        int y = getScrollY();
        if (follow && getChildAt(0).getHeight() - getHeight() - y <= Ui.dp(getContext(), 24)) return this::bottom;
        // 맨 위에 보이던 말이 사라질 수도 있으므로 그 아래 말들의 자리도 함께 적어 둔다
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (int i = 0; i < shown.size(); i++) {
            Chat.Row r = shown.get(i);
            View v = list.getChildAt(i);
            if (r.kind == Chat.Kind.DAY || r.open || list.getTop() + v.getBottom() <= y) continue;
            seen.put(r.items.get(0).id, list.getTop() + v.getTop() - y);
        }
        return () -> {
            for (Map.Entry<String, Integer> e : seen.entrySet()) {
                int i = Chat.find(shown, e.getKey());
                if (i < 0) continue;
                scrollTo(0, list.getTop() + list.getChildAt(i).getTop() - e.getValue());
                return;
            }
            bottom();
        };
    }

    /** 화면을 돌리면 말의 너비가 달라지므로 모두 다시 그린다. */
    @Override protected void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        Runnable place = settle != null ? settle : keep(true);
        list.removeAllViews();
        shown = List.of();
        redraw();
        after(place);
    }

    private View line(Chat.Row r, ZoneId zone) {
        Context c = getContext();
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        if (r.kind == Chat.Kind.DAY) {
            TextView d = Ui.text(c, r.day, 13, Ui.SOFT);
            d.setGravity(Gravity.CENTER);
            d.setPadding(0, Ui.dp(c, 18), 0, Ui.dp(c, 4));
            d.setLayoutParams(p);
            return d;
        }
        p.topMargin = Ui.dp(c, 10);
        if (r.kind == Chat.Kind.GROUP) {
            Button b = Ui.button(c, "일하는 동안 들린 말 " + r.items.size() + "개 " + (r.open ? "▴" : "▾"), false, v -> {
                chat.toggle(r);
                redraw();
            });
            b.setLayoutParams(p);
            return b;
        }
        History.Item i = r.items.get(0);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(i.mine ? Gravity.END : Gravity.START);
        TextView t = Ui.text(c, i.text, 16, Ui.INK);
        t.setLineSpacing(0, 1.2f);
        t.setTextIsSelectable(true);
        t.setPadding(Ui.dp(c, 12), Ui.dp(c, 9), Ui.dp(c, 12), Ui.dp(c, 9));
        t.setBackground(Ui.round(i.mine ? 0xffd9e4fb : 0xffe9ebf0, Ui.dp(c, 14)));
        t.setMaxWidth(getResources().getDisplayMetrics().widthPixels * 4 / 5);
        TextView when = Ui.text(c, (i.mine ? "나 " : "폰adb ") + i.time(zone), 12, Ui.SOFT);
        when.setPadding(Ui.dp(c, 4), Ui.dp(c, 2), Ui.dp(c, 4), 0);
        box.addView(t, new LinearLayout.LayoutParams(-2, -2));
        box.addView(when, new LinearLayout.LayoutParams(-2, -2));
        box.setLayoutParams(p);
        return box;
    }
}

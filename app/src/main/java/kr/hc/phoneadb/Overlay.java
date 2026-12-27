package kr.hc.phoneadb;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.drawable.GradientDrawable;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import kr.hc.phoneadb.core.PhoneState;
import kr.hc.phoneadb.core.Place;
import kr.hc.phoneadb.core.Screen;
import kr.hc.phoneadb.core.Strip;

import java.util.Map;
import java.util.Objects;
import java.util.function.Consumer;

/** 다른 앱 위에 뜨는 작은 창: 말풍선과, 그 옆의 한 줄 문구나 카드, 끄는 동안에만 보이는 아래쪽 띠. 화면 전체를 덮는 창은 만들지 않는다. */
final class Overlay {
    interface Actions {
        /** 계속 듣기를 켜거나 끈다. */
        void listen();
        void open();
        void stop();
        /** 듣는 중인 말을 버린다. */
        void drop();
        /** 듣는 중인 말을 기다리지 않고 바로 보낸다. */
        void sendNow();
        void unfold();
        /** 결과 카드를 만졌다. */
        void touched();
        void answer(PhoneState.Confirm c, boolean allow);
        void closeResult();
        void resend();
        void discard();
        /** 말풍선을 띠에 놓았다. */
        void off();
    }

    private static final Map<Hearing.Look, Integer> COLORS = Map.of(Hearing.Look.OFF, Ui.BLUE, Hearing.Look.HEARING, 0xff15803d,
            Hearing.Look.SPEAKING, 0xff14532d, Hearing.Look.RESTING, 0xff7fb797, Hearing.Look.WAITING, 0xff7c3aed);
    private static final Map<Hearing.Look, String> NAMES = Map.of(Hearing.Look.OFF, "듣기 꺼짐", Hearing.Look.HEARING, "듣는 중",
            Hearing.Look.SPEAKING, "말을 받는 중", Hearing.Look.RESTING, "듣기 쉬는 중",
            Hearing.Look.WAITING, "마이크 켜라는 말을 기다리는 중");

    private final Context c;
    private final Actions act;
    private final WindowManager wm;
    /** 보내기를 두 번 누르면 둘째 누름이 그 자리에 새로 뜬 중단에 닿으므로, 이 동안의 중단은 받지 않는다. */
    private static final long TWICE_MS = 1000;

    private final SharedPreferences prefs;
    private long sentAt = -TWICE_MS;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ImageView bubble;
    private final GradientDrawable circle;
    private final TextView strip;
    private final Drag drag;
    private final WindowManager.LayoutParams bubbleAt, panelAt, stripAt;
    private final int gap, margin;

    private Place.Area area;
    private Place.Box at;
    private View panel;
    private boolean card;
    /** 봇이 누르겠다고 알린 자리. 그 뒤에 뜨는 카드도 이 자리를 덮지 않는다. */
    private Point keepClear;
    private String shown = "";
    private TextView left;
    /** 듣는 중인 글. 창을 새로 만들지 않고 글만 바꾼다. */
    private TextView live;
    private Hearing.Look face = Hearing.Look.OFF;

    Overlay(Context c, Actions act) {
        this.c = c;
        this.act = act;
        wm = c.getSystemService(WindowManager.class);
        prefs = Ui.prefs(c);
        gap = Ui.dp(c, 6);
        margin = Ui.dp(c, 12);
        circle = Ui.round(Ui.BLUE, Ui.dp(c, 24));
        circle.setStroke(Ui.dp(c, 2), Color.WHITE);
        bubble = new ImageView(c);
        bubble.setImageResource(R.drawable.talk);
        bubble.setBackground(circle);
        bubble.setPadding(Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12), Ui.dp(c, 12));
        bubble.setContentDescription("폰adb " + NAMES.get(face));
        bubble.setFilterTouchesWhenObscured(true);
        bubble.setOnClickListener(v -> act.listen());
        bubble.setOnLongClickListener(v -> {
            act.open();
            return true;
        });
        drag = new Drag();
        bubble.setOnTouchListener(drag);
        bubbleAt = params("폰adb 말풍선");
        panelAt = params("폰adb 카드");
        measureArea();
        at = home();
        put(bubbleAt, at);
        strip = Ui.text(c, "", 16, Color.WHITE);
        strip.setGravity(Gravity.CENTER);
        strip.setVisibility(View.GONE);
        stripAt = params("폰adb 끄는 띠");
        stripAt.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        wm.addView(strip, stripAt);             // 말풍선보다 먼저 띄워야 말풍선 아래에 놓인다
        wm.addView(bubble, bubbleAt);
    }

    void remove() {
        ui.removeCallbacksAndMessages(null);
        closePanel();
        wm.removeView(bubble);
        wm.removeView(strip);
    }

    private WindowManager.LayoutParams params(String title) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        p.setTitle(title);
        // 좌표를 adb 가 쓰는 실제 화면 좌표와 맞춘다.
        if (Build.VERSION.SDK_INT >= 30) {
            p.setFitInsetsTypes(0);
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else {
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return p;
    }

    private static void put(WindowManager.LayoutParams p, Place.Box b) {
        p.x = b.x;
        p.y = b.y;
        p.width = b.w;
        p.height = b.h;
    }

    @SuppressWarnings("deprecation")
    private void measureArea() {
        Point size = new Point();
        c.getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        area = new Place.Area(size.x, size.y, bar("status_bar_height"), bar("navigation_bar_height"));
    }

    @SuppressLint({"DiscouragedApi", "InternalInsetResource"})
    private int bar(String name) {
        int id = c.getResources().getIdentifier(name, "dimen", "android");
        return id == 0 ? Ui.dp(c, 24) : c.getResources().getDimensionPixelSize(id);
    }

    /** 사용자가 놓아 둔 자리. 화면을 돌려도 맞도록 높이는 비율로 기억한다. */
    private Place.Box home() {
        return Place.snap(prefs.getBoolean("left", false) ? 0 : area.w, Math.round(prefs.getFloat("high", 0.35f) * area.h),
                Ui.dp(c, 48), area);
    }

    void goHome() {
        keepClear = null;
        move(home());
    }

    void turned() {
        drag.quit();
        measureArea();
        shown = "";
        closePanel();
        goHome();
    }

    void hide(boolean hidden) {
        if (hidden && drag.moving) {
            drag.quit();
            goHome();
        }
        bubble.setVisibility(hidden ? View.GONE : View.VISIBLE);
        showPanel();
    }

    /** 끄는 동안에는 띠의 글을 가리지 않게 문구나 카드를 숨긴다. */
    private void showPanel() {
        if (panel != null) panel.setVisibility(drag.moving ? View.GONE : bubble.getVisibility());
    }

    private void paintStrip(boolean in) {
        strip.setText(in ? "놓으면 꺼집니다" : "여기에 놓으면 꺼집니다");
        strip.setBackgroundColor(in ? 0xffb91c1c : 0xe61c2130);
    }

    private void moveBubble(Place.Box to) {
        at = to;
        put(bubbleAt, at);
        wm.updateViewLayout(bubble, bubbleAt);
    }

    private void move(Place.Box to) {
        moveBubble(to);
        if (panel != null) {
            put(panelAt, panelBox());
            wm.updateViewLayout(panel, panelAt);
        }
    }

    private Place.Box panelBox() {
        int w = panel.getMeasuredWidth(), h = panel.getMeasuredHeight();
        return card ? Place.card(at, w, h, gap, area) : Place.beside(at, w, h, gap, area);
    }

    /** 누를 자리를 비운다. 창이 실제로 옮겨진 것을 확인한 뒤 done 에 성공 여부를 알린다. */
    void avoid(int x, int y, Consumer<Boolean> done) {
        keepClear = new Point(x, y);
        Place.Box to = clearSpot();
        if (!to.equals(at)) move(to);
        check(x, y, 25, done);
    }

    private Place.Box clearSpot() {
        int w = panel == null ? 0 : panel.getMeasuredWidth(), h = panel == null ? 0 : panel.getMeasuredHeight();
        return Place.avoid(keepClear.x, keepClear.y, margin, at, w, h, card, gap, area);
    }

    private void check(int x, int y, int tries, Consumer<Boolean> done) {
        ui.postDelayed(() -> {
            boolean clear = settled(bubble, bubbleAt, x, y, margin) && (panel == null || settled(panel, panelAt, x, y, margin));
            if (clear || tries == 0) done.accept(clear);
            else check(x, y, tries - 1, done);
        }, 40);
    }

    private static boolean settled(View v, WindowManager.LayoutParams want, int x, int y, int margin) {
        if (v.getVisibility() != View.VISIBLE) return true;
        int[] p = new int[2];
        v.getLocationOnScreen(p);
        return p[0] == want.x && p[1] == want.y && !new Place.Box(p[0], p[1], v.getWidth(), v.getHeight()).covers(x, y, margin);
    }

    /** 색은 이어서 부르는 show 가 칠한다.
     *  @param awake 화면이 저절로 꺼지지 않게 할지 */
    void face(Hearing.Look to, boolean awake) {
        if (to != face) {
            face = to;
            bubble.setImageResource(to == Hearing.Look.OFF ? R.drawable.talk : R.drawable.hear);
            bubble.setContentDescription("폰adb " + NAMES.get(to));
        }
        int flags = awake ? bubbleAt.flags | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                : bubbleAt.flags & ~WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (flags == bubbleAt.flags) return;
        bubbleAt.flags = flags;
        wm.updateViewLayout(bubble, bubbleAt);
    }

    /** @param asked 문구 위에 함께 보일 시킨 말. 없으면 빈 글
     *  @param block 허용할 수 없는 이유. 허용할 수 있으면 null */
    void show(Screen s, String asked, PhoneState.Confirm confirm, String block, boolean down) {
        boolean ask = s.kind == Screen.Kind.CONFIRM || s.kind == Screen.Kind.UNSENT;
        circle.setColor(down ? Ui.GRAY : ask ? Ui.ORANGE : COLORS.get(face));
        boolean heard = s.kind == Screen.Kind.HEARD;
        String now = s.kind + "|" + s.canStop + "|" + (heard ? "" : s.text) + "|" + asked + "|" + (ask && confirm != null ? confirm.id + block : "");
        if (!Objects.equals(now, shown)) {
            shown = now;
            closePanel();
            if (s.kind != Screen.Kind.IDLE) openPanel(s, asked, confirm, block);
        }
        if (heard && !live.getText().toString().equals(s.text)) {
            live.setText(s.text);
            measureLine((LinearLayout) panel);
            put(panelAt, panelBox());
            wm.updateViewLayout(panel, panelAt);
        }
        if (left != null && confirm != null) left.setText(confirm.left + "초 남음");
    }

    private void closePanel() {
        if (panel != null) wm.removeView(panel);
        panel = null;
        left = live = null;
    }

    private void openPanel(Screen s, String asked, PhoneState.Confirm confirm, String block) {
        card = s.kind == Screen.Kind.CONFIRM || s.kind == Screen.Kind.RESULT || s.kind == Screen.Kind.UNSENT;
        LinearLayout box = new LinearLayout(c) {
            @Override public boolean dispatchTouchEvent(MotionEvent e) {
                act.touched();
                return super.dispatchTouchEvent(e);
            }
        };
        box.setFilterTouchesWhenObscured(true);
        box.setBackgroundResource(R.drawable.card);
        box.setMinimumHeight(Ui.dp(c, 48));
        if (card) {
            fillCard(box, s, confirm, block);
            box.measure(View.MeasureSpec.makeMeasureSpec(Place.cardWidth(Ui.dp(c, 420), at.w, gap, margin, area), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Place.maxCard(area), View.MeasureSpec.AT_MOST));
        } else if (s.kind == Screen.Kind.FOLDED) {
            box.addView(Ui.button(c, "답 보기", false, v -> act.unfold()), new LinearLayout.LayoutParams(-2, Ui.dp(c, 48)));
            measureLine(box);
        } else {
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setPadding(Ui.dp(c, 12), Ui.dp(c, 3), Ui.dp(c, s.canStop || s.kind == Screen.Kind.HEARD ? 3 : 12), Ui.dp(c, 3));
            TextView t = Ui.text(c, s.text, 14, Ui.INK);
            t.setSingleLine(true);
            t.setEllipsize(TextUtils.TruncateAt.END);
            if (s.kind == Screen.Kind.HEARD) {
                t.setEllipsize(TextUtils.TruncateAt.START);         // 방금 한 말이 보이게 앞을 줄인다
                t.setGravity(Gravity.CENTER_VERTICAL);
                t.setMinHeight(Ui.dp(c, 42));
                t.setOnClickListener(v -> act.drop());
                live = t;
            }
            box.addView(asked.isEmpty() ? t : under(asked, t), new LinearLayout.LayoutParams(-2, -2, 1));
            if (s.canStop) addButton(box, Ui.button(c, "중단", false, v -> {
                if (SystemClock.elapsedRealtime() - sentAt > TWICE_MS) act.stop();
            }));
            if (live != null) addButton(box, Ui.button(c, "보내기", true, v -> {     // 중단이 있든 없든 늘 끝자리에 둔다
                sentAt = SystemClock.elapsedRealtime();
                act.sendNow();
            }));
            measureLine(box);
        }
        panel = box;
        showPanel();
        if (keepClear != null) {
            Place.Box to = clearSpot();
            if (!to.equals(at)) moveBubble(to);
        }
        put(panelAt, panelBox());
        wm.addView(panel, panelAt);
    }

    private void addButton(LinearLayout box, View button) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, Ui.dp(c, 42));
        p.leftMargin = gap;
        box.addView(button, p);
    }

    /** 듣는 중에는 글이 길어져도 단추가 움직이지 않게 너비를 고정한다. */
    private void measureLine(LinearLayout box) {
        box.measure(View.MeasureSpec.makeMeasureSpec(Math.min(area.w - at.w - 3 * gap, Ui.dp(c, live == null ? 280 : 320)),
                        live == null ? View.MeasureSpec.AT_MOST : View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
    }

    /** 시킨 말 한 줄 아래에 지금 하는 일을 놓는다. */
    private View under(String asked, TextView doing) {
        TextView said = Ui.text(c, "“" + asked + "”", 13, Ui.SOFT);
        said.setSingleLine(true);
        said.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout both = new LinearLayout(c);
        both.setOrientation(LinearLayout.VERTICAL);
        both.addView(said);
        both.addView(doing);
        return both;
    }

    private void fillCard(LinearLayout box, Screen s, PhoneState.Confirm confirm, String block) {
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Ui.dp(c, 16);
        box.setPadding(pad, Ui.dp(c, 12), pad, Ui.dp(c, 12));
        TextView body = Ui.text(c, s.text, 16, Ui.INK);
        body.setPadding(0, Ui.dp(c, 6), 0, Ui.dp(c, 8));
        ScrollView scroll = new ScrollView(c);
        scroll.setScrollbarFadingEnabled(false);
        scroll.addView(body);
        LinearLayout row = new LinearLayout(c);
        String title;
        switch (s.kind) {
            case CONFIRM:
                title = "허용할까요? · " + confirm.riskKo;
                Button allow = Ui.button(c, "허용", true, v -> act.answer(confirm, true));
                Ui.look(allow, true, block == null);
                addButtons(row, Ui.button(c, "거부", false, v -> act.answer(confirm, false)), allow);
                break;
            case UNSENT:
                title = "보내지 못한 요청";
                if (s.canStop) addButtons(row, Ui.button(c, "중단", false, v -> act.stop()));
                addButtons(row, Ui.button(c, "지우기", false, v -> act.discard()), Ui.button(c, "다시 보내기", true, v -> act.resend()));
                break;
            default:
                title = "결과 · 누르면 닫힙니다";
                box.setOnClickListener(v -> act.closeResult());
                body.setOnClickListener(v -> act.closeResult());
                break;
        }
        TextView head = Ui.text(c, title, 14, s.kind == Screen.Kind.RESULT ? Ui.SOFT : Ui.ORANGE);
        box.addView(head);
        box.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1));
        if (s.kind == Screen.Kind.CONFIRM) {
            if (block != null) box.addView(Ui.text(c, block, 14, Ui.ORANGE));
            left = Ui.text(c, confirm.left + "초 남음", 13, Ui.SOFT);
            left.setPadding(0, 0, 0, Ui.dp(c, 8));
            box.addView(left);
        }
        if (row.getChildCount() > 0) box.addView(row);
    }

    private void addButtons(LinearLayout row, Button... buttons) {
        for (Button b : buttons) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, Ui.dp(c, 48), 1);
            b.setSingleLine(true);
            if (row.getChildCount() > 0) p.leftMargin = Ui.dp(c, 10);
            row.addView(b, p);
        }
    }

    /** 끌면 옮기고, 놓으면 가까운 가장자리에 붙인다. 아래쪽 띠에 놓으면 끈다. 누르기와 길게 누르기는 View 에 맡긴다. */
    private final class Drag implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(c).getScaledTouchSlop();
        private float downX, downY;
        private int fromX, fromY;
        private boolean moving;
        private Strip off;

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouch(View v, MotionEvent e) {
            float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    fromX = at.x;
                    fromY = at.y;
                    moving = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (!moving && Math.hypot(dx, dy) > slop) {
                        moving = true;
                        v.cancelLongPress();
                        v.setPressed(false);
                        begin();
                    }
                    if (moving) {
                        move(new Place.Box(fromX + Math.round(dx), fromY + Math.round(dy), at.w, at.h));
                        follow(v, e.getRawY());
                    }
                    return moving;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!moving) return false;
                    follow(v, e.getRawY());
                    boolean drop = off.in() && e.getActionMasked() == MotionEvent.ACTION_UP;
                    end();
                    if (drop) {
                        hide(true);
                        act.off();
                        return true;
                    }
                    keepClear = null;
                    move(Place.snap(at.x, at.y, at.w, area));
                    prefs.edit().putBoolean("left", at.x == 0).putFloat("high", (float) at.y / area.h).apply();
                    return true;
                default:
                    return moving;
            }
        }

        private void begin() {
            off = new Strip(area, Ui.dp(c, 72), downY);
            put(stripAt, off.box);
            strip.setPadding(0, 0, 0, area.bottom);
            paintStrip(false);
            strip.setVisibility(View.VISIBLE);
            wm.updateViewLayout(strip, stripAt);
            showPanel();
        }

        private void follow(View v, float y) {
            if (!off.move(y)) return;
            paintStrip(off.in());
            if (off.in()) v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }

        private void end() {
            moving = false;
            strip.setVisibility(View.GONE);
            showPanel();
        }

        /** 끄는 도중에 화면이 돌거나 말풍선이 숨었다. 손가락을 뗐다가 다시 대야 끌 수 있다. */
        void quit() {
            if (moving) end();
            downX = Float.NaN;
        }
    }
}

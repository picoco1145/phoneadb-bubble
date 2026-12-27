package kr.hc.phoneadb;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 앱의 첫 화면. 지난 대화를 보여 주고 말풍선을 켜고 끈다. */
public final class MainActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refresh;
    private TextView status;
    private Button power, above, others;
    private ChatView chat;
    /** 화면에 써 둔 상태. 같으면 다시 쓰지 않는다. */
    private String shown;

    static void open(Context c) { c.startActivity(new Intent(c, MainActivity.class)); }

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        status = Ui.text(this, "", 15, Ui.INK);
        power = Ui.button(this, "", true, v -> {
            if (BubbleService.me != null) BubbleService.turnOff(this);
            else BubbleService.start(this);
            ui.postDelayed(refresh, 300);
        });
        above = Ui.button(this, "다른 앱 위에 표시 허용하기", false, v -> settings(this, Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
        others = Ui.button(this, "마이크와 알림 허용하기", false, v -> requestPermissions(Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO}, 1));
        chat = new ChatView(this);

        int side = Ui.dp(this, 14), gap = Ui.dp(this, 8);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(side, gap, side, gap);
        top.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        for (Button b : new Button[]{power, Ui.button(this, "설정", false, v -> startActivity(new Intent(this, SettingsActivity.class)))}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.leftMargin = gap;
            top.addView(b, p);
        }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setFitsSystemWindows(true);
        box.addView(top);
        for (Button b : new Button[]{above, others}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
            p.setMargins(side, 0, side, gap);
            box.addView(b, p);
        }
        box.addView(chat, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(box);
    }

    static void settings(Context c, String action) { c.startActivity(new Intent(action, Uri.parse("package:" + c.getPackageName()))); }

    @Override protected void onStart() {
        super.onStart();
        BubbleService s = BubbleService.me;
        chat.start(s == null ? null : s.state);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    @Override protected void onStop() {
        chat.stop();
        super.onStop();
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] got) { refresh(); }

    static boolean mic(Context c) { return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED; }

    static boolean tell(Context c) {
        return Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    static String link(BubbleService s) {
        return s.link.fails() > 0 ? "맥 연결: 연결되지 않음" : s.state == null ? "맥 연결: 확인하는 중" : "맥 연결: 연결됨";
    }

    private void refresh() {
        BubbleService s = BubbleService.me;
        boolean draw = Settings.canDrawOverlays(this), rest = mic(this) && tell(this);
        String text = s == null ? "말풍선 꺼짐" : "말풍선 켜짐\n" + link(s), now = text + draw + rest;
        if (!now.equals(shown)) {
            shown = now;
            status.setText(text);
            power.setText(s == null ? "켜기" : "끄기");
            Ui.look(power, true, s != null || draw);         // 허용을 거두었어도 켜져 있으면 끌 수 있다
            above.setVisibility(draw ? View.GONE : View.VISIBLE);
            others.setVisibility(rest ? View.GONE : View.VISIBLE);
        }
        chat.look(s == null ? null : s.state);
        ui.removeCallbacks(refresh);
        ui.postDelayed(refresh, 1000);
    }
}

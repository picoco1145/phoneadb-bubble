package kr.hc.phoneadb;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 지문 열쇠, 맥 연결, 허용 상태를 글로 보여 주는 화면 */
public final class SettingsActivity extends Activity {
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable refresh = this::refresh;
    private TextView status;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int pad = Ui.dp(this, 20);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        status = Ui.text(this, "", 16, Ui.INK);
        status.setLineSpacing(0, 1.3f);
        box.addView(status);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = Ui.dp(this, 12);
        box.addView(Ui.button(this, "앱 정보 열기(배터리 제한 없음으로 두기)", false,
                v -> MainActivity.settings(this, Settings.ACTION_APPLICATION_DETAILS_SETTINGS)), p);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(box);
        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    @Override protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }

    private void refresh() {
        BubbleService s = BubbleService.me;
        String bubble = s == null ? "말풍선: 꺼짐" : "말풍선: 켜짐\n" + MainActivity.link(s)
                + "\n지문 열쇠: " + (s.key.block == null ? "등록됨(" + s.key.name + ")" : s.key.block);
        String text = bubble
                + "\n다른 앱 위에 표시: " + (Settings.canDrawOverlays(this) ? "허용됨" : "필요함")
                + "\n마이크: " + (MainActivity.mic(this) ? "허용됨" : "말하기에 필요함")
                + "\n알림: " + (MainActivity.tell(this) ? "허용됨" : "작업 완료 알림과 말풍선 끄기 단추에 필요함");
        if (!text.contentEquals(status.getText())) status.setText(text);
        ui.postDelayed(refresh, 1000);
    }
}

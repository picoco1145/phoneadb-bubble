package kr.hc.phoneadb;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** 여러 화면이 같이 쓰는 모양과 저장소 */
final class Ui {
    static final int BLUE = 0xff2f5fd0, GRAY = 0xff7a808c, ORANGE = 0xffc2410c, INK = 0xff1c2130, SOFT = 0xff5b6272;

    private Ui() { }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("app", Context.MODE_PRIVATE); }

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static GradientDrawable round(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    static TextView text(Context c, String s, int sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    static Button button(Context c, String s, boolean strong, View.OnClickListener click) {
        Button b = new Button(c, null, 0);
        b.setText(s);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setGravity(Gravity.CENTER);
        b.setClickable(true);
        b.setFocusable(true);
        b.setMinHeight(dp(c, 48));
        b.setMinWidth(dp(c, 64));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        b.setFilterTouchesWhenObscured(true);
        b.setOnClickListener(click);
        look(b, strong, true);
        return b;
    }

    static void look(Button b, boolean strong, boolean enabled) {
        b.setEnabled(enabled);
        b.setTextColor(!enabled ? 0xff9aa0ab : strong ? Color.WHITE : BLUE);
        int back = !enabled ? 0xffe6e8ed : strong ? BLUE : 0xffe9effc;
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), round(back, dp(b.getContext(), 10)), null));
    }
}

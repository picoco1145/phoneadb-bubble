package kr.hc.phoneadb;

import android.content.pm.ApplicationInfo;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodInfo;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.InputMethodSubtype;

import kr.hc.phoneadb.core.TypeText;

/** 봇이 글자를 넣을 때만 잠깐 쓰는 입력기. 자판을 그리지 않으며, 스스로 원래 키보드로 돌아간다. */
public final class HangulIme extends InputMethodService {
    private static final long GIVE_UP_MS = 10_000, AFTER_TYPE_MS = 300;

    static HangulIme me;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable leave = this::leave;
    private boolean started;

    @Override public void onCreate() {
        super.onCreate();
        me = this;
        ui.postDelayed(leave, GIVE_UP_MS);
    }

    @Override public void onDestroy() {
        ui.removeCallbacks(leave);
        if (me == this) me = null;
        super.onDestroy();
    }

    @Override public View onCreateInputView() { return null; }

    @Override public boolean onEvaluateInputViewShown() {
        super.onEvaluateInputViewShown();
        return false;
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        started = true;
    }

    @Override public void onFinishInput() {
        super.onFinishInput();
        started = false;
    }

    /** 글자를 받을 칸이 이어져 있는지 */
    boolean ready() { return started && getCurrentInputEditorInfo() != null && getCurrentInputConnection() != null; }

    /** 넣지 못하면 이유를, 넣었으면 null 을 돌려준다. */
    String type(String text) {
        ui.removeCallbacks(leave);
        ui.postDelayed(leave, AFTER_TYPE_MS);
        if (!ready()) return "no-field";
        String no = TypeText.refuseField(getCurrentInputEditorInfo().inputType);
        if (no != null) return no;
        InputConnection to = getCurrentInputConnection();
        return to.commitText(text, 1) ? null : "no-field";
    }

    private void leave() {
        ui.postDelayed(leave, GIVE_UP_MS);          // 돌아가지 못하면 다시 시도한다
        if (switchToPreviousInputMethod()) return;
        InputMethodManager m = getSystemService(InputMethodManager.class);
        for (InputMethodInfo i : m.getEnabledInputMethodList()) {
            boolean system = (i.getServiceInfo().applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
            if (system && !i.getPackageName().equals(getPackageName()) && isKeyboard(m, i)) {
                switchInputMethod(i.getId());
                return;
            }
        }
    }

    private static boolean isKeyboard(InputMethodManager m, InputMethodInfo i) {
        for (InputMethodSubtype s : m.getEnabledInputMethodSubtypeList(i, true)) {
            if ("keyboard".equals(s.getMode())) return true;
        }
        return false;
    }
}

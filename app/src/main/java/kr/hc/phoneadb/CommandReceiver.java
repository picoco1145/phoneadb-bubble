package kr.hc.phoneadb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;

import kr.hc.phoneadb.core.TypeText;

import java.util.function.Consumer;

/** adb shell 만 보낼 수 있는 명령. 결과 1 은 성공, 2 는 거절이다. 글자 자체는 결과나 로그에 남기지 않는다. HEAR --es file 만 알아들은 글을 결과로 준다. */
public final class CommandReceiver extends BroadcastReceiver {
    private static final int OK = 1, NO = 2, WAIT_MS = 50, TRIES = 60;

    private final Handler ui = new Handler(Looper.getMainLooper());

    @Override public void onReceive(Context c, Intent i) {
        String action = String.valueOf(i.getAction());
        if (action.equals("kr.hc.phoneadb.TYPE")) {
            TypeText t = TypeText.decode(i.getStringExtra("b64"));
            if (t.refused != null) answer(null, NO, "refused=" + t.refused);
            else type(goAsync(), t, TRIES);
        } else if (action.equals("kr.hc.phoneadb.AVOID")) {
            if (!i.hasExtra("x") || !i.hasExtra("y")) {
                answer(null, NO, "refused=no-point");
            } else if (BubbleService.me == null) {
                answer(null, OK, "off");
            } else {
                PendingResult r = goAsync();
                BubbleService.me.avoid(i.getIntExtra("x", 0), i.getIntExtra("y", 0),
                        s -> answer(r, s.equals("ok") ? OK : NO, s.equals("ok") ? s : "refused=" + s));
            }
        } else if (action.equals("kr.hc.phoneadb.HEAR")) {
            PendingResult r = goAsync();
            Consumer<String> done = s -> answer(r, s.startsWith("refused=") ? NO : OK, s);
            if (i.hasExtra("file")) HearCheck.file(c, i.getStringExtra("file"), done);
            else HearCheck.status(c, done);
        } else {
            answer(null, NO, "refused=unknown");
        }
    }

    private void answer(PendingResult later, int code, String data) {
        if (later == null) {
            setResultCode(code);
            setResultData(data);
        } else {
            later.setResultCode(code);
            later.setResultData(data);
            later.finish();
        }
    }

    /** 입력기를 막 켰으면 칸과 이어질 때까지 잠깐 기다린다. */
    private void type(PendingResult r, TypeText t, int tries) {
        HangulIme ime = HangulIme.me;
        if (tries > 0 && (ime == null || !ime.ready())) {
            ui.postDelayed(() -> type(r, t, tries - 1), WAIT_MS);
            return;
        }
        String no = ime == null ? "no-ime" : ime.type(t.text);
        answer(r, no == null ? OK : NO, no == null ? "count=" + t.count : "refused=" + no);
    }
}

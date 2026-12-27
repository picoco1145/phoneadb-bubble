package kr.hc.phoneadb;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;

/** 마이크 권한을 묻고 듣기를 켠 뒤 닫히는 투명한 화면. 앱이 화면 앞에 있어야만 마이크를 켤 수 있을 때도 쓴다. */
public final class MicActivity extends Activity {
    private boolean asked;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        asked = saved != null;
    }

    @Override protected void onResume() {
        super.onResume();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            BubbleService s = BubbleService.me;
            end(s == null || s.hear() ? null : "마이크를 켤 수 없습니다");
        } else if (!asked) {
            asked = true;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] got) {
        if (got.length > 0 && got[0] != PackageManager.PERMISSION_GRANTED) end("마이크 권한이 없어 들을 수 없습니다");
    }

    private void end(String note) {
        if (note != null && BubbleService.me != null) BubbleService.me.note(note);
        finish();
    }
}

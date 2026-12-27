package kr.hc.phoneadb;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** 말이나 글로 시키는 작은 창. 마이크는 말하기를 눌러 듣는 동안에만 켠다. */
public final class InputActivity extends Activity implements RecognitionListener {
    private static final String ASK = "무엇을 할까요?";

    /** 보내지 않고 닫은 글. 다시 열면 이어서 쓴다. */
    private static String draft = "";

    private EditText edit;
    private TextView note;
    private ImageButton mic;
    private SpeechRecognizer ear;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int pad = Ui.dp(this, 14);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, pad, pad, pad);
        note = Ui.text(this, ASK, 14, Ui.SOFT);
        edit = new EditText(this);
        edit.setHint("예: 배터리가 얼마나 남았는지 알려 줘");
        edit.setTextSize(17);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        edit.setMaxLines(5);
        edit.setText(draft);
        edit.setSelection(draft.length());
        mic = new ImageButton(this);
        mic.setImageResource(R.drawable.mic);
        mic.setContentDescription("말하기");
        mic.setOnClickListener(v -> {
            if (ear == null) listen();
            else ear.stopListening();
        });
        micLook(false);
        Button send = Ui.button(this, "보내기", true, v -> send());
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(mic, new LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 48)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1);
        p.leftMargin = Ui.dp(this, 10);
        row.addView(send, p);
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(note, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(Ui.button(this, "지난 대화", false, v -> {
            MainActivity.open(this);
            finish();
        }), new LinearLayout.LayoutParams(-2, Ui.dp(this, 48)));
        box.addView(top);
        box.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        box.addView(row);
        setContentView(box);
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        getWindow().setGravity(Gravity.BOTTOM);
        edit.requestFocus();
    }

    @Override protected void onResume() {
        super.onResume();
        if (BubbleService.me != null) BubbleService.me.hide(true);
    }

    @Override protected void onPause() {
        endListening(null);
        draft = edit.getText().toString();
        if (BubbleService.me != null) BubbleService.me.hide(false);
        super.onPause();
    }

    private void send() {
        String text = edit.getText().toString().trim();
        if (ear != null) {                          // 말한 내용을 글자로 보여 준 뒤에만 보낸다
            ear.stopListening();
            note.setText("말한 내용을 글자로 바꾸는 중입니다. 확인하고 보내기를 다시 눌러 주세요.");
        } else if (text.isEmpty()) {
            note.setText("보낼 말을 먼저 적어 주세요.");
        } else if (BubbleService.me == null) {
            note.setText("말풍선이 꺼져 있어 보낼 수 없습니다.");
        } else if (!BubbleService.me.request(text, false)) {
            note.setText("앞 요청을 아직 보내지 못했습니다. 이 창을 닫고 확인해 주세요.");
        } else {
            edit.setText("");
            finish();
        }
    }

    // ---- 말하기

    private void micLook(boolean on) {
        mic.setBackground(Ui.round(on ? 0xffffd9c7 : 0xffe9effc, Ui.dp(this, 10)));
    }

    private void listen() {
        if (ear != null) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            note.setText("이 폰에 음성 인식 기능이 없습니다.");
            return;
        }
        ear = SpeechRecognizer.createSpeechRecognizer(this);
        ear.setRecognitionListener(this);
        ear.startListening(new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true));
        note.setText("마이크를 준비하는 중입니다.");
        micLook(true);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] got) {
        if (got.length > 0 && got[0] == PackageManager.PERMISSION_GRANTED) listen();
        else note.setText("마이크 권한이 없어 말하기를 쓸 수 없습니다.");
    }

    private void endListening(String say) {
        if (ear == null) return;
        ear.destroy();
        ear = null;
        micLook(false);
        note.setText(say == null ? ASK : say);
    }

    private static String first(Bundle b) {
        List<String> all = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return all == null || all.isEmpty() ? "" : all.get(0);
    }

    @Override public void onReadyForSpeech(Bundle b) { note.setText("듣고 있습니다. 말씀하세요."); }

    @Override public void onPartialResults(Bundle b) {
        if (!first(b).isEmpty()) note.setText(first(b));
    }

    @Override public void onResults(Bundle b) {
        String said = first(b);
        if (!said.isEmpty()) {
            int from = Math.min(edit.getSelectionStart(), edit.getSelectionEnd());
            int to = Math.max(edit.getSelectionStart(), edit.getSelectionEnd());
            boolean space = from > 0 && !Character.isWhitespace(edit.getText().charAt(from - 1));
            edit.getText().replace(from, to, space ? " " + said : said);
        }
        endListening(said.isEmpty() ? "알아듣지 못했습니다. 다시 말씀해 주세요." : "내용을 확인하고 보내기를 누르세요.");
    }

    @Override public void onError(int code) {
        boolean unheard = code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
        endListening(unheard ? "알아듣지 못했습니다. 다시 말씀해 주세요." : "음성 인식을 쓸 수 없습니다(오류 " + code + ").");
    }

    @Override public void onBeginningOfSpeech() { }

    @Override public void onRmsChanged(float v) { }

    @Override public void onBufferReceived(byte[] b) { }

    @Override public void onEndOfSpeech() { note.setText("글자로 바꾸는 중입니다."); }

    @Override public void onEvent(int type, Bundle b) { }
}

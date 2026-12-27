package kr.hc.phoneadb;

import android.annotation.TargetApi;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

/** 음성 인식기 하나. 말 하나의 소리를 파이프로 넣고 글을 받는다. 메인 스레드에서만 쓴다. */
@TargetApi(33)
final class Recognizer implements RecognitionListener {
    interface Got {
        /** 지금까지 알아들은 글. 빈 글일 수 있다. */
        void text(String text);

        /** @param error 0은 정상으로 끝남, NO_ANSWER 는 답이 없음, 나머지는 SpeechRecognizer 의 오류 번호 */
        void done(int error);
    }

    static final int NO_ANSWER = -1;
    private static final long GAP_MS = 30;
    private static final byte[] END = new byte[0];

    /** 구글 인식기에 알려 주는 말. 앱 이름을 비슷한 다른 말로 적지 않게 한다. */
    private static final List<String> NAMES = List.of("설정", "크롬", "계산기", "시계", "달력", "캘린더", "갤러리", "카메라", "내 파일",
            "메시지", "연락처", "삼성노트", "플레이스토어", "유튜브", "지도", "네이버", "네이버지도", "카카오톡", "카카오맵", "배민", "배달의민족",
            "쿠팡", "밀리의 서재", "토스", "와이파이", "블루투스", "디스플레이", "소리", "배터리", "위치", "저장공간", "앱 목록", "접근성", "날짜",
            "멈춰", "그만", "중단", "마이크 켜", "마이크 꺼", "클로드");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Context c;
    private final ComponentName who;
    private SpeechRecognizer r;
    private Got got;
    private Feed feed;
    private long endedAt;

    Recognizer(Context c, ComponentName who) {
        this.c = c;
        this.who = who;
    }

    static boolean installed(Context c, ComponentName who) {
        try {
            c.getPackageManager().getServiceInfo(who, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** 앞 인식이 끝났거나 취소된 뒤에만 부른다. 소리는 바로 넣어도 된다. */
    void start(Got got) {
        this.got = got;
        try {
            feed = new Feed();
        } catch (IOException e) {
            feed = null;
            ui.post(() -> finish(NO_ANSWER));
            return;
        }
        feed.start();
        ui.postDelayed(this::begin, Math.max(0, endedAt + GAP_MS - SystemClock.elapsedRealtime()));
    }

    private void begin() {
        if (r == null) {
            r = SpeechRecognizer.createSpeechRecognizer(c, who);
            r.setRecognitionListener(this);
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ko-KR")
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, feed.from)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, Mic.RATE);
        if (who.equals(Parts.GOOGLE)) {
            i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, new ArrayList<>(NAMES));
        }
        r.startListening(i);
    }

    void add(byte[] pcm) {
        if (feed != null) feed.queue.add(pcm);
    }

    /** 소리를 다 넣었다. 이 시간 안에 답이 없으면 실패로 끝낸다. */
    void end(long limitMs) {
        add(END);
        ui.postDelayed(() -> finish(NO_ANSWER), limitMs);
    }

    private void finish(int error) {
        if (got == null) return;
        Got g = got;
        clear();
        if (error == NO_ANSWER || error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED) destroy();
        g.done(error);
    }

    private void clear() {
        got = null;
        ui.removeCallbacksAndMessages(null);
        if (feed != null) feed.close();
        feed = null;
        endedAt = SystemClock.elapsedRealtime();
    }

    /** 하던 인식을 버린다. 늦게 온 답이 다음 말에 섞이지 않도록 인식기를 새로 만든다. */
    void cancel() {
        if (got == null) return;
        clear();
        destroy();
    }

    void destroy() {
        if (got != null) clear();
        if (r != null) r.destroy();
        r = null;
    }

    private void heard(Bundle b) {
        List<String> all = b == null ? null : b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (got != null && all != null && !all.isEmpty()) got.text(all.get(0));
    }

    @Override public void onReadyForSpeech(Bundle b) {
        if (feed != null) feed.closeFrom();         // 인식기가 자기 몫을 받았다. 더 일찍 닫으면 오류 5가 난다.
    }

    @Override public void onPartialResults(Bundle b) { heard(b); }

    @Override public void onResults(Bundle b) {
        heard(b);
        finish(0);
    }

    @Override public void onError(int code) { finish(code); }

    @Override public void onBeginningOfSpeech() { }

    @Override public void onRmsChanged(float v) { }

    @Override public void onBufferReceived(byte[] b) { }

    @Override public void onEndOfSpeech() { }

    @Override public void onEvent(int type, Bundle b) { }

    /** 파이프에 쓰는 스레드. 인식기가 늦게 읽어도 메인 스레드와 녹음이 기다리지 않는다. */
    private static final class Feed extends Thread {
        final BlockingQueue<byte[]> queue = new LinkedBlockingQueue<>();
        final ParcelFileDescriptor from;
        private final ParcelFileDescriptor to;

        Feed() throws IOException {
            super("말 넣기");
            ParcelFileDescriptor[] pipe = ParcelFileDescriptor.createPipe();
            from = pipe[0];
            to = pipe[1];
        }

        @Override public void run() {
            try (OutputStream out = new ParcelFileDescriptor.AutoCloseOutputStream(to)) {
                for (byte[] b = queue.take(); b != END; b = queue.take()) out.write(b);
            } catch (IOException | InterruptedException e) {
                queue.clear();                      // 인식기가 먼저 끝냈다. 결과는 인식기의 답으로 안다.
            }
        }

        void closeFrom() {
            try {
                from.close();
            } catch (IOException e) {
                queue.clear();
            }
        }

        void close() {
            closeFrom();
            queue.clear();
            queue.add(END);
        }
    }
}

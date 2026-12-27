package kr.hc.phoneadb;

import android.content.Intent;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.speech.RecognitionService;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 파이프로 받은 소리에서 글자를 읽어 답하는 가짜 인식기 */
abstract class FakeRecognition extends RecognitionService {
    /** ok, empty(빈 글), silent(답하지 않음), 또는 오류 번호. 오류는 소리를 다 받은 뒤에 낸다. */
    abstract String mode();

    @Override protected void onStartListening(Intent i, Callback to) {
        ParcelFileDescriptor from = i.getParcelableExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE);
        new Thread(() -> listen(from, to)).start();
    }

    private void listen(ParcelFileDescriptor from, Callback to) {
        String mode = mode();
        StringBuilder text = new StringBuilder();
        try (DataInputStream in = new DataInputStream(new ParcelFileDescriptor.AutoCloseInputStream(from))) {
            to.readyForSpeech(new Bundle());
            byte[] beat = new byte[Sound.BEAT];
            while (true) {
                try {
                    in.readFully(beat);
                } catch (EOFException e) {
                    break;
                }
                char ch = FakeSound.letter(beat);
                if (ch == 0) continue;
                text.append(ch);
                if (!mode.equals("empty") && !mode.equals("silent")) to.partialResults(bundle(text.toString()));
            }
            if (mode.equals("ok")) to.results(new Bundle());        // 구글 인식기처럼 마지막 글은 중간 글로만 준다
            else if (mode.equals("empty")) to.results(bundle(""));
            else if (!mode.equals("silent")) to.error(Integer.parseInt(mode));
        } catch (IOException | RemoteException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Bundle bundle(String text) {
        Bundle b = new Bundle();
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(List.of(text)));
        return b;
    }

    @Override protected void onStopListening(Callback to) { }

    @Override protected void onCancel(Callback to) { }
}

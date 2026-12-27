package kr.hc.phoneadb;

import android.annotation.SuppressLint;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

/** 마이크를 16kHz 모노로 읽는다. 읽은 소리는 메모리에만 있다. */
final class Mic implements Sound {
    static final int RATE = 16000;

    private final AudioRecord r;

    /** @throws RuntimeException 마이크를 열 수 없을 때 */
    @SuppressLint("MissingPermission")      // 듣기를 켜기 전에 BubbleService 가 확인한다
    Mic() {
        r = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(BEAT * 20)        // 읽기가 잠깐 늦어도 소리를 잃지 않게 2초를 잡는다
                .build();
        try {
            r.startRecording();
            if (r.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) throw new IllegalStateException("녹음을 시작하지 못함");
        } catch (RuntimeException e) {
            r.release();
            throw e;
        }
    }

    @Override public int session() { return r.getAudioSessionId(); }

    @Override public boolean read(byte[] beat) {
        for (int n = 0; n < beat.length; ) {
            int got = r.read(beat, n, beat.length - n);
            if (got <= 0) return false;
            n += got;
        }
        return true;
    }

    @Override public void stop() { r.stop(); }

    @Override public void release() { r.release(); }
}

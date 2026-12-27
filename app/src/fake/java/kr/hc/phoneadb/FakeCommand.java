package kr.hc.phoneadb;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

/** 가상 폰 시험에서 adb 로 소리와 인식기의 답을 정한다. */
public final class FakeCommand extends BroadcastReceiver {
    /** 붙잡아 두지 않으면 소리가 끝나기 전에 치워질 수 있다. */
    private static AudioTrack track;

    @Override public void onReceive(Context c, Intent i) {
        if (i.hasExtra("google")) FakeGoogle.mode = i.getStringExtra("google");
        if (i.hasExtra("device")) FakeDevice.mode = i.getStringExtra("device");
        if (i.hasExtra("say")) FakeSound.say(i.getStringExtra("say"), i.getIntExtra("soft", 0));
        if (i.hasExtra("tone")) tone(i.getIntExtra("tone", 0));
        setResultCode(1);
    }

    /** 폰이 소리를 내게 한다. */
    private static void tone(int ms) {
        int rate = 16000;
        short[] wave = new short[rate / 1000 * ms];
        for (int k = 0; k < wave.length; k++) wave[k] = (short) (12000 * Math.sin(2 * Math.PI * 440 * k / rate));
        if (track != null) track.release();
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(wave.length * 2)
                .build();
        track.write(wave, 0, wave.length);
        track.play();
    }
}

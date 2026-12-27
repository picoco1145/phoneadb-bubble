package kr.hc.phoneadb;

import android.os.SystemClock;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/** 0.1초 토막마다 글자 하나를 실은 소리. 토막이 잘리거나 겹치거나 빠지면 글자가 그대로 달라진다. */
final class FakeSound implements Sound {
    private static final Queue<byte[]> next = new ConcurrentLinkedQueue<>();
    private static final int LOUD = 1500, LOW = 4;
    private static int last = 1_000_000;

    private final int session = ++last;
    private volatile boolean stopped;
    private long at = SystemClock.elapsedRealtime();

    /** 마이크처럼 연 뒤에 난 소리만 들린다. */
    FakeSound() { next.clear(); }

    /** @param soft 앞에서 이만큼의 글자는 주변 소음만큼 작게 낸다. '_' 는 조용한 토막이다. */
    static void say(String text, int soft) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            next.add(ch == '_' ? beat('\0', LOW) : beat(ch, i < soft ? LOW : LOUD));
        }
    }

    /** 글자의 비트를 앞 16개 표본의 가장 낮은 자리에 싣는다. */
    private static byte[] beat(char ch, int size) {
        byte[] b = new byte[BEAT];
        for (int i = 0; i < BEAT / 2; i++) {
            int v = (i % 2 == 0 ? size : -size) * 2 | (i < 16 ? ch >> i & 1 : 0);
            b[2 * i] = (byte) v;
            b[2 * i + 1] = (byte) (v >> 8);
        }
        return b;
    }

    static char letter(byte[] b) {
        int ch = 0;
        for (int i = 0; i < 16; i++) ch |= (b[2 * i] & 1) << i;
        return (char) ch;
    }

    @Override public int session() { return session; }

    @Override public boolean read(byte[] beat) {
        at += 100;
        SystemClock.sleep(Math.max(0, at - SystemClock.elapsedRealtime()));
        if (stopped) return false;
        byte[] b = next.poll();
        System.arraycopy(b == null ? beat('\0', LOW) : b, 0, beat, 0, BEAT);
        return true;
    }

    @Override public void stop() { stopped = true; }

    @Override public void release() { }
}

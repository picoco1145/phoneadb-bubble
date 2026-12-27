package kr.hc.phoneadb.core;

/** 알림이 울리는 진동. 마이크가 그 소리를 말로 받아쓰지 않게 언제 울리는지 안다. */
public final class Buzz {
    /** 알림을 띄운 뒤 진동이 시작되기까지의 여유 */
    private static final long LAG_MS = 600;
    private static final long[] TWICE = {0, 100, 120, 100};

    private long until = Long.MIN_VALUE;

    public static long[] pattern() { return TWICE.clone(); }

    public void start(long now) {
        until = now + LAG_MS;
        for (long ms : TWICE) until += ms;
    }

    public boolean on(long now) { return now < until; }
}

package kr.hc.phoneadb.core;

/** 맥과의 연결. 한 번의 실패로는 끊겼다고 하지 않는다. */
public final class Link {
    static final int DOWN_AFTER = 2;

    private int fails;

    public synchronized void good() { fails = 0; }

    public synchronized void fail() { fails++; }

    public synchronized int fails() { return fails; }

    public synchronized boolean down() { return fails >= DOWN_AFTER; }
}

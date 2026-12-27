package kr.hc.phoneadb.core;

/** 마이크가 꺼져 있는지 본다. 소리가 2초 넘게 모두 0이거나 시스템이 소리를 끊었을 때다. */
public final class Mute {
    private static final int LIMIT = 20;

    private int zeros;
    private boolean told;

    /** 이번 토막에서 처음 알았으면 true */
    public boolean beat(int rms, boolean silenced) {
        zeros = rms == 0 ? zeros + 1 : 0;
        boolean off = silenced || zeros > LIMIT;
        boolean fresh = off && !told;
        told = off;
        return fresh;
    }
}

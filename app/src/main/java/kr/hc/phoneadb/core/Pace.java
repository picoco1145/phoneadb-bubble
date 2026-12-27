package kr.hc.phoneadb.core;

/** 상태를 다음에 언제 읽을지 정한다. */
public final class Pace {
    private Pace() { }

    /** 밀리초. 읽지 않아야 하면 -1
     *  @param wait 말풍선으로 시킨 일을 기다리는지 */
    public static long next(boolean busy, Notice.Wait wait, boolean screenOn, int fails) {
        if (!screenOn && wait == Notice.Wait.LATE) return -1;
        if (!screenOn && wait == Notice.Wait.YES) return fails < Link.DOWN_AFTER ? 3000 : 15000;
        if (fails > 0) {
            if (!screenOn) return -1;
            return fails < Link.DOWN_AFTER ? 2000 : busy ? 5000 : 15000;
        }
        return busy ? 1000 : wait != Notice.Wait.NO ? 3000 : screenOn ? 15000 : -1;
    }
}

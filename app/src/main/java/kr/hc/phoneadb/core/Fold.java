package kr.hc.phoneadb.core;

/** 결과 카드를 읽을 시간이 지나면 접는다. */
public final class Fold {
    private String id = "";
    private long wait, from = -1;
    private boolean folded;

    public static long readMs(String text) { return Math.min(30_000, 6000 + 100L * text.length()); }

    /** 카드가 보인다. 같은 카드가 이미 보이고 있으면 시간을 이어서 센다. */
    public void shown(String id, String text, long now) {
        if (!id.equals(this.id)) {
            this.id = id;
            folded = false;
            from = -1;
        }
        wait = readMs(text);
        if (from < 0) from = now;
    }

    /** 카드가 다른 것에 가려졌다. */
    public void away() { from = -1; }

    public void touch(long now) { from = now; }

    /** 지금 접을 때가 되었으면 접고 true */
    public boolean due(long now) {
        if (folded || from < 0 || now - from < wait) return false;
        folded = true;
        from = -1;
        return true;
    }

    public boolean folded(String id) { return folded && id.equals(this.id); }

    public void unfold() { folded = false; }
}

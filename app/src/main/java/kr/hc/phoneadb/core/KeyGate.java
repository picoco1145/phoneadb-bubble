package kr.hc.phoneadb.core;

/** 지문 열쇠를 쓸 수 있는지 기억하고, 언제 다시 확인할지 정한다. */
public final class KeyGate {
    private static final long RETRY_MS = 60_000, LOST_RETRY_MS = 3000;

    /** 허용할 수 없는 이유. 허용할 수 있으면 null */
    public String block = "지문 열쇠를 확인하는 중입니다.";
    public String name = "";

    private boolean busy;
    private long startedAt, nextAt;

    public boolean busy() { return busy; }

    public boolean due(long now) { return !busy && block != null && now >= nextAt; }

    public void begin(long now) {
        busy = true;
        startedAt = now;
    }

    /** @param lost 연결이 안 되어 알아내지 못했다. 이미 확인한 열쇠라면 계속 쓴다. 서명은 서버가 다시 검사한다. */
    public void done(String why, String name, boolean lost) {
        busy = false;
        nextAt = startedAt + (lost ? LOST_RETRY_MS : RETRY_MS);
        if (lost && block == null) return;
        block = why;
        this.name = name;
    }
}

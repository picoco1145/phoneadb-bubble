package kr.hc.phoneadb.core;

/** 말풍선이 읽은 상태를 보고 최근 대화를 다시 읽을 때를 정한다. */
public final class Watch {
    private static final long AGAIN_MS = 15_000;

    /** 마지막으로 대화를 읽기 시작할 때의 상태. 모르면 null */
    private String seen;
    private long wait = Long.MIN_VALUE;

    private static String mark(PhoneState s) { return s == null ? null : s.working + " " + (s.result == null ? "" : s.result.id); }

    public boolean due(PhoneState s, long now) { return s != null && now >= wait && !mark(s).equals(seen); }

    /** 최근 대화를 읽기 시작한다. */
    public void begin(PhoneState s) {
        seen = mark(s);
        wait = Long.MIN_VALUE;
    }

    /** 읽지 못했다. 잠시 뒤에 같은 상태여도 다시 읽는다. */
    public void failed(long now) {
        seen = null;
        wait = now + AGAIN_MS;
    }
}

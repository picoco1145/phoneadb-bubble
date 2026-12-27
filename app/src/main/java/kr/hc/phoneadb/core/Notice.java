package kr.hc.phoneadb.core;

/** 시킨 일이 어떻게 됐는지 언제 알리고 언제 지울지 정한다. */
public final class Notice {
    /** 떠 있는 알림. 늘 하나뿐이다. */
    public enum Kind { NONE, DONE, CONFIRM, STUCK }

    /** 시킨 일을 기다리는지. LATE 는 1시간 넘게 기다린 것이다. */
    public enum Wait { NO, YES, LATE }

    private static final long QUIET_MS = 30_000, LATE_MS = 3_600_000;

    private Kind up;
    private boolean first = true, waiting;
    /** 멈췄다고 알렸다. 그 뒤에라도 답이 오거나 다시 일하면 이어서 본다. */
    private boolean stuck;
    /** 끝났다고 알린 뒤로 봇이 다시 일하지 않았다. */
    private boolean told;
    private long askedAt;
    /** 봇이 쉬는 것을 처음 본 때. 일하고 있으면 -1 */
    private long idleAt = -1;
    private String lastResult = "", lastConfirm = "";

    /** @param up 앱이 다시 떴을 때 이미 떠 있던 알림 */
    public Notice(Kind up) { this.up = up; }

    /** 말풍선으로 보낸 요청이 봇에게 전달되었다. */
    public void sent(long now) {
        await(now);
        clear();
    }

    private void await(long now) {
        waiting = true;
        stuck = told = false;
        askedAt = now;
        idleAt = -1;
    }

    /** 새로 읽은 상태를 본다.
     *  @param sending 말풍선의 요청을 보내는 중인지. 응답을 잃어 다시 보내는 사이에 그 일이 끝났을 수 있다.
     *  @return 새로 띄울 알림. 없으면 NONE */
    public Kind see(PhoneState s, long now, boolean sending) {
        if (up == Kind.CONFIRM && s.confirm == null) up = Kind.NONE;
        if (first && !waiting && s.working) await(now);
        boolean fresh = !s.working && s.confirm == null && s.result != null && !s.result.id.equals(lastResult);
        boolean early = fresh && sending && !first && !s.stop;      // 전달을 확인한 뒤에 알리도록 아직 본 것으로 치지 않는다
        first = false;
        if (fresh && !early) lastResult = s.result.id;
        if (s.stop) {
            waiting = stuck = false;
            return Kind.NONE;
        }
        if (s.working || s.confirm != null) {
            if (stuck) waiting = true;
            stuck = told = false;
            idleAt = -1;
            if (s.confirm == null || s.confirm.id.equals(lastConfirm)) return Kind.NONE;
            lastConfirm = s.confirm.id;
            return up = Kind.CONFIRM;
        }
        if (early || !waiting && !stuck) return Kind.NONE;
        if (fresh) {
            waiting = told = true;
            stuck = false;
            idleAt = now;
            return up = Kind.DONE;
        }
        if (stuck) return Kind.NONE;
        if (idleAt < 0) idleAt = now;
        if (now - idleAt < QUIET_MS) return Kind.NONE;
        waiting = false;
        if (told || s.result != null) return Kind.NONE;
        stuck = true;
        return up = Kind.STUCK;
    }

    public Kind up() { return up; }

    /** 결과 카드를 보았거나 새로 시키려 한다. 확인 알림은 확인이 사라져야 지운다. */
    public void clear() {
        if (up != Kind.CONFIRM) up = Kind.NONE;
    }

    public Wait waits(long now) { return !waiting ? Wait.NO : now - askedAt < LATE_MS ? Wait.YES : Wait.LATE; }
}

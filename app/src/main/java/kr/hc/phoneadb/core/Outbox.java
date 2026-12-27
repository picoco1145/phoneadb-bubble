package kr.hc.phoneadb.core;

import java.util.Map;
import java.util.UUID;

/**
 * 보낼 요청 하나를 맡는다. 전달될 때까지 같은 rid 를 써서 두 번 전달되지 않게 하고, 실패하면 글을 남겨 알린다.
 * 서버가 400번대로 답한 rid 는 다시 써도 같은 답만 오므로 비운다. 빈 rid 는 다시 보낼 때 새로 만든다는 뜻이다.
 */
public final class Outbox {
    public static final long RETRY_MS = 3000, GIVE_UP_MS = 60_000;

    private enum Phase { EMPTY, WAITING, SENDING, FAILED }

    private Phase phase = Phase.EMPTY;
    private String text = "", rid = "", reason = "";
    /** 계속 듣기가 받아쓴 말인지. 다시 보내도 같은 값을 보낸다. */
    private boolean voice;
    private long firstAt, nextAt;

    /** 앞 요청이 남아 있으면 받지 않고 false 를 돌려준다. */
    public synchronized boolean put(String text, boolean voice, String rid, long now) {
        if (phase != Phase.EMPTY) return false;
        this.text = text;
        this.voice = voice;
        this.rid = rid;
        start(now);
        return true;
    }

    private void start(long now) {
        phase = Phase.WAITING;
        reason = "";
        firstAt = nextAt = now;
    }

    /** 지금 보내야 하면 true. 부른 쪽은 반드시 reply 나 lost 로 끝을 알린다. */
    public synchronized boolean begin(long now) {
        if (phase != Phase.WAITING || now < nextAt) return false;
        phase = Phase.SENDING;
        return true;
    }

    public synchronized void reply(int code, String body, long now) {
        Net.Reply r = new Net.Reply(code, body);
        if (r.ok()) {
            phase = Phase.EMPTY;
            text = rid = reason = "";
        } else if (code >= 500) {
            lost(now);
        } else {
            if (code >= 400) rid = "";
            fail(r.error());
        }
    }

    public synchronized void lost(long now) {
        if (now - firstAt >= GIVE_UP_MS) {
            fail("맥에 연결되지 않아 보내지 못했습니다.");
        } else {
            phase = Phase.WAITING;
            nextAt = now + RETRY_MS;
        }
    }

    private void fail(String why) {
        phase = Phase.FAILED;
        reason = why;
    }

    public synchronized void retry(long now) {
        if (phase != Phase.FAILED) return;
        if (rid.isEmpty()) rid = UUID.randomUUID().toString();
        start(now);
    }

    public synchronized void discard() {
        if (phase == Phase.FAILED) phase = Phase.EMPTY;
    }

    public synchronized boolean empty() { return phase == Phase.EMPTY; }

    public synchronized boolean failed() { return phase == Phase.FAILED; }

    public synchronized String text() { return text; }

    public synchronized String rid() { return rid; }

    public synchronized String reason() { return reason; }

    /** 서버에 보낼 글 */
    public synchronized String json() {
        return voice ? Json.object("text", text, "rid", rid, "voice", true) : Json.object("text", text, "rid", rid);
    }

    public synchronized String save() {
        return phase == Phase.EMPTY ? "" : Json.object("text", text, "rid", rid, "reason", reason, "voice", voice);
    }

    /** 저장된 요청은 저절로 보내지 않는다. 사용자가 다시 보내기를 눌러야 한다. */
    public static Outbox load(String saved) {
        Outbox o = new Outbox();
        if (saved == null || saved.isEmpty()) return o;
        try {
            Map<?, ?> m = PhoneState.map(Json.parse(saved));
            o.text = PhoneState.str(m, "text");
            o.rid = PhoneState.str(m, "rid");
            o.voice = Boolean.TRUE.equals(m.get("voice"));
            String why = PhoneState.str(m, "reason");
            o.fail(why.isEmpty() ? "앱이 다시 켜져서 전달됐는지 확인하지 못했습니다. 다시 보내도 한 번만 전달됩니다." : why);
        } catch (BadReply e) {
            return new Outbox();
        }
        return o;
    }
}

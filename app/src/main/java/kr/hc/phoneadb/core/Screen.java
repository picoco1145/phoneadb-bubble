package kr.hc.phoneadb.core;

/** 지금 무엇을 보여 줄지 정한다. */
public final class Screen {
    /** 말풍선만, 한 줄 문구, 확인 카드, 결과 카드, 보내지 못한 요청 카드, 듣는 중인 글, 접은 결과 */
    public enum Kind { IDLE, LINE, CONFIRM, RESULT, UNSENT, HEARD, FOLDED }

    public final Kind kind;
    public final String text;
    public final boolean canStop;
    /** 시킨 일을 보내거나 하는 중이라는 문구인지. 이때만 시킨 말을 함께 보인다. */
    public final boolean doing;

    private Screen(Kind kind, String text, boolean canStop) { this(kind, text, canStop, false); }

    private Screen(Kind kind, String text, boolean canStop, boolean doing) {
        this.kind = kind;
        this.text = text;
        this.canStop = canStop;
        this.doing = doing;
    }

    /**
     * @param p        마지막으로 읽은 상태. 아직 없으면 null
     * @param answered 이미 답한 확인 번호
     * @param closed   닫은 결과 번호
     * @param justSent 요청을 막 전달해서 봇이 곧 시작할 때
     * @param heard    듣는 중인 글. 없으면 빈 글
     * @param note     3초 동안 보일 안내. 없으면 빈 글
     * @param folded   결과를 "답 보기"로 접었는지
     */
    public static Screen of(PhoneState p, boolean down, Outbox out, String answered, String closed, boolean justSent,
                            String heard, String note, boolean folded) {
        boolean ask = p != null && p.confirm != null && !p.confirm.id.equals(answered);
        boolean canStop = !down && p != null && !p.stop && (p.working || p.bot.equals("blocked"));
        if (out.failed() && (down || !ask)) return new Screen(Kind.UNSENT, out.reason() + "\n\n" + out.text(), canStop);
        if (!down && ask) return new Screen(Kind.CONFIRM, p.confirm.what, true);
        if (!heard.isEmpty()) return new Screen(Kind.HEARD, heard, canStop);
        if (!note.isEmpty()) return line(note, canStop);
        if (down) return line(out.empty() ? "맥에 연결되지 않음" : "맥에 연결되지 않아 다시 보내는 중", false);
        if (!out.empty()) return doing("요청을 보내는 중", false);
        boolean result = p != null && p.result != null && !p.result.id.equals(closed);
        if (result && !folded) return new Screen(Kind.RESULT, p.result.text, false);
        if (p != null) {
            if (p.working && p.stop) return doing("멈추는 중", false);
            if (p.working) return doing(p.lastStep == null ? "생각하는 중" : p.lastStep, true);
            if (p.bot.equals("blocked")) return doing("맥의 봇 창이 답을 기다림", true);
            if (justSent) return doing("봇이 시작하는 중", true);
        }
        return new Screen(result ? Kind.FOLDED : Kind.IDLE, "", false);
    }

    private static Screen doing(String text, boolean canStop) { return new Screen(Kind.LINE, text, canStop, true); }

    private static Screen line(String text, boolean canStop) { return new Screen(Kind.LINE, text, canStop); }
}

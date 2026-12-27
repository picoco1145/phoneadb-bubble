package kr.hc.phoneadb.core;

import java.util.EnumSet;
import java.util.Set;

/** 켜 둔 채로 듣기를 쉬는 까닭과, 화면이 오래 꺼졌을 때 끄는 때 */
public final class Rest {
    /** 앞의 것을 먼저 보여 준다. */
    public enum Why {
        SCREEN(""), WINDOW(""), CARD(""), OFFLINE(""),
        CALL("통화가 끝나면 다시 듣습니다"), OTHER("다른 앱이 마이크를 쓰고 있습니다"), SOUND("소리가 그치면 다시 듣습니다");

        /** 3초 보여 줄 글. 화면에 이미 까닭이 보이면 비어 있다. */
        public final String note;

        Why(String note) { this.note = note; }
    }

    private static final long OFF_MS = 30 * 60_000;

    private Why why;
    private long darkAt = -1;

    /** 보여 줄 까닭이 바뀌었으면 true */
    public boolean see(Set<Why> all, long now) {
        if (!all.contains(Why.SCREEN)) darkAt = -1;
        else if (darkAt < 0) darkAt = now;
        Why first = all.isEmpty() ? null : EnumSet.copyOf(all).iterator().next();
        boolean changed = first != why;
        why = first;
        return changed;
    }

    /** 쉬는 까닭. 듣고 있으면 null */
    public Why why() { return why; }

    /** 화면이 꺼지거나 잠긴 채 30분이 지났는지 */
    public boolean over(long now) { return darkAt >= 0 && now - darkAt >= OFF_MS; }
}

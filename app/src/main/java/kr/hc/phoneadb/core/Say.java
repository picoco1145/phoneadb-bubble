package kr.hc.phoneadb.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 말 하나. 소리는 인식이 끝날 때까지만 들고 있고 어디에도 적지 않는다. */
public final class Say {
    private final List<byte[]> pcm = new ArrayList<>();
    private final List<Integer> sizes = new ArrayList<>();
    private String text = "";
    private boolean any;

    boolean ended, dropped;
    /** Route 가 쓰는 기록: 인식기마다 넣은 횟수, 같은 인식기에 다시 넣었는지 */
    int google, device;
    boolean repeat, repeated;
    Route.To last;

    public void add(byte[] b, int rms) {
        pcm.add(b);
        sizes.add(rms);
    }

    /** 0.1초 토막들. 뒤에 더해지기만 한다. */
    public List<byte[]> pcm() { return pcm; }

    public boolean ended() { return ended; }

    /** 인식기가 준 글을 적는다. 빈 글은 무시하고 false 를 돌려준다. */
    public boolean heard(String t) {
        if (t == null || t.trim().isEmpty()) return false;
        text = t.trim();
        return any = true;
    }

    public String text() { return text; }

    /** 다른 인식기까지 통틀어 글이 하나라도 나온 적이 있는지 */
    public boolean any() { return any; }

    /** 다시 인식하기 전에 잘린 중간 글을 버린다. */
    public void restart() { text = ""; }

    /** 소리 가운데 작은 쪽(아래 20%)의 크기 */
    int low() {
        List<Integer> s = new ArrayList<>(sizes);
        Collections.sort(s);
        return s.isEmpty() ? 0 : s.get(s.size() / 5);
    }
}

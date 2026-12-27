package kr.hc.phoneadb.core;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** 점검용 최근 사건. 메모리에만 두며, 들은 글은 넣지 않는다. */
public final class Trail {
    private static final int KEEP = 40;

    private final ArrayDeque<String> all = new ArrayDeque<>();

    public void add(String event) {
        if (all.size() == KEEP) all.remove();
        all.add(event);
    }

    public List<String> all() { return new ArrayList<>(all); }
}

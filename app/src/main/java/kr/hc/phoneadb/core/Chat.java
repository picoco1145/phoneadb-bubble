package kr.hc.phoneadb.core;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 불러온 지난 대화를 이어 붙이고, 화면에 보일 줄의 차례를 정한다. */
public final class Chat {
    /** 들린 말이 이만큼 이어지면 접는다. */
    private static final int FOLD = 3;

    public enum Kind { DAY, SAID, GROUP }

    /** 화면의 한 줄. 날짜, 말 하나, 접었다 폈다 하는 묶음 가운데 하나다. */
    public static final class Row {
        public final Kind kind;
        public final String day;
        /** 말이면 그 하나, 묶음이면 든 말 모두 */
        public final List<History.Item> items;
        /** 묶음을 펴 두었는지. 폈으면 든 말이 다음 줄부터 이어진다. */
        public final boolean open;

        private Row(Kind kind, String day, List<History.Item> items, boolean open) {
            this.kind = kind;
            this.day = day;
            this.items = items;
            this.open = open;
        }

        private boolean same(Row r) { return kind == r.kind && day.equals(r.day) && open == r.open && Chat.same(items, r.items); }
    }

    private List<History.Item> items = new ArrayList<>();
    private boolean more;
    /** 펴 둔 묶음에 든 말 */
    private final Set<String> open = new HashSet<>();

    /** 불러온 가장 앞의 말. 없으면 null */
    public History.Item first() { return items.isEmpty() ? null : items.get(0); }

    /** 불러온 것보다 앞의 대화가 더 있다. */
    public boolean more() { return more; }

    /** 처음부터 새로 채운다. */
    public void fresh(History h) {
        items = new ArrayList<>(h.items);
        more = h.more;
        open.clear();
    }

    /** 앞의 대화를 붙인다. */
    public void older(History h) {
        items.addAll(0, h.items);
        more = h.more;
    }

    /**
     * 다시 읽은 최근 대화를 합친다. 달라졌으면 true.
     * 봇이 "-"로 답한 말은 서버가 나중에 빼므로, 덧붙이지 않고 겹치는 자리부터 모두 바꾼다.
     */
    public boolean latest(History h) {
        int at = h.items.isEmpty() ? -1 : index(h.items.get(0).id);
        List<History.Item> now = new ArrayList<>(at < 0 ? List.of() : items.subList(0, at));
        now.addAll(h.items);
        boolean before = at > 0 ? more : h.more;
        boolean changed = before != more || !same(items, now);
        items = now;
        more = before;
        return changed;
    }

    private int index(String id) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).id.equals(id)) return i;
        return -1;
    }

    /** 묶음을 펴거나 접는다. */
    public void toggle(Row group) {
        for (History.Item i : group.items) {
            if (group.open) open.remove(i.id);
            else open.add(i.id);
        }
    }

    public List<Row> rows(ZoneId zone) {
        List<Row> out = new ArrayList<>();
        String day = null;
        for (int i = 0; i < items.size(); ) {
            String today = items.get(i).day(zone);
            if (!today.equals(day)) out.add(new Row(Kind.DAY, today, List.of(), false));
            day = today;
            int end = i;
            while (end < items.size() && items.get(end).heard && items.get(end).day(zone).equals(day)) end++;
            boolean fold = end - i >= FOLD, opened = false;
            if (fold) {
                List<History.Item> group = List.copyOf(items.subList(i, end));
                opened = group.stream().anyMatch(x -> open.contains(x.id));
                out.add(new Row(Kind.GROUP, "", group, opened));
            }
            end = Math.max(end, i + 1);                      // 들린 말이 아니면 그 하나만 넣는다
            for (; i < end; i++) if (!fold || opened) out.add(new Row(Kind.SAID, "", List.of(items.get(i)), false));
        }
        return out;
    }

    private static boolean same(List<History.Item> a, List<History.Item> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) if (!a.get(i).same(b.get(i))) return false;
        return true;
    }

    /** 앞에서부터 같은 줄의 수 */
    public static int head(List<Row> a, List<Row> b) {
        int n = 0;
        while (n < Math.min(a.size(), b.size()) && a.get(n).same(b.get(n))) n++;
        return n;
    }

    /** 뒤에서부터 같은 줄의 수. 앞에서부터 센 줄은 빼고 센다. */
    public static int tail(List<Row> a, List<Row> b) {
        int n = 0, left = Math.min(a.size(), b.size()) - head(a, b);
        while (n < left && a.get(a.size() - 1 - n).same(b.get(b.size() - 1 - n))) n++;
        return n;
    }

    /** 그 말이 보이는 줄. 접힌 묶음에 들었으면 묶음 줄이다. 없으면 -1 */
    public static int find(List<Row> rows, String id) {
        for (int i = 0; i < rows.size(); i++) {
            Row r = rows.get(i);
            if (r.kind == Kind.GROUP && r.open) continue;
            for (History.Item x : r.items) if (x.id.equals(id)) return i;
        }
        return -1;
    }
}

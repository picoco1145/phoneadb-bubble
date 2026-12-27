package kr.hc.phoneadb.core;

/** 말풍선과 카드가 놓일 자리를 계산한다. 단위는 화면 픽셀이다. */
public final class Place {
    private Place() { }

    /** 화면 크기와, 위아래에서 비워 둘 높이 */
    public static final class Area {
        public final int w, h, top, bottom;

        public Area(int w, int h, int top, int bottom) {
            this.w = w;
            this.h = h;
            this.top = top;
            this.bottom = bottom;
        }
    }

    public static final class Box {
        public final int x, y, w, h;

        public Box(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        public boolean covers(int px, int py, int margin) {
            return px >= x - margin && px < x + w + margin && py >= y - margin && py < y + h + margin;
        }

        public boolean overlaps(Box o) { return x < o.x + o.w && o.x < x + w && y < o.y + o.h && o.y < y + h; }

        @Override public boolean equals(Object other) {
            if (!(other instanceof Box)) return false;
            Box o = (Box) other;
            return x == o.x && y == o.y && w == o.w && h == o.h;
        }

        @Override public int hashCode() { return ((x * 31 + y) * 31 + w) * 31 + h; }

        @Override public String toString() { return "(" + x + "," + y + " " + w + "x" + h + ")"; }
    }

    private static int clamp(int v, int min, int max) { return Math.max(min, Math.min(v, max)); }

    private static int fitY(int y, int h, Area a) { return clamp(y, a.top, a.h - a.bottom - h); }

    /** 놓은 자리에서 가까운 왼쪽이나 오른쪽 가장자리 */
    public static Box snap(int x, int y, int size, Area a) {
        return new Box(x + size / 2 < a.w / 2 ? 0 : a.w - size, fitY(y, size, a), size, size);
    }

    /** 말풍선의 화면 안쪽 옆 */
    public static Box beside(Box bubble, int w, int h, int gap, Area a) {
        int x = bubble.x + bubble.w / 2 < a.w / 2 ? bubble.x + bubble.w + gap : bubble.x - gap - w;
        return new Box(x, fitY(bubble.y + (bubble.h - h) / 2, h, a), w, h);
    }

    private static boolean wide(Area a) { return a.w > a.h; }

    /** 말풍선 아래. 자리가 없으면 위. 가로 화면은 위아래가 좁아서 옆 */
    public static Box card(Box bubble, int w, int h, int gap, Area a) {
        if (wide(a)) return beside(bubble, w, h, gap, a);
        int below = bubble.y + bubble.h + gap;
        int y = below + h <= a.h - a.bottom ? below : bubble.y - gap - h;
        return new Box((a.w - w) / 2, fitY(y, h, a), w, h);
    }

    /** 카드가 이보다 높으면 화면 가운데를 눌러야 할 때 비킬 자리가 없다. 가로 화면에서는 너비를 대신 줄인다. */
    public static int maxCard(Area a) { return (a.h - a.top - a.bottom) * (wide(a) ? 100 : 38) / 100; }

    /** 가로 화면에서는 말풍선과 카드가 화면 반쪽에 들어가야 반대쪽으로 비킬 수 있다. */
    public static int cardWidth(int max, int bubble, int gap, int margin, Area a) {
        return Math.min(max, wide(a) ? a.w / 2 - bubble - gap - margin : a.w - 4 * gap);
    }

    /** 누를 자리를 가리지 않는 말풍선 자리. 지금 자리가 괜찮으면 그대로 두고, 아니면 먼 모서리부터 찾는다. */
    public static Box avoid(int px, int py, int margin, Box bubble, int w, int h, boolean card, int gap, Area a) {
        int s = bubble.w;
        int farX = px < a.w / 2 ? a.w - s : 0, nearX = a.w - s - farX;
        int farY = py < a.h / 2 ? a.h - a.bottom - s : a.top, nearY = py < a.h / 2 ? a.top : a.h - a.bottom - s;
        Box far = new Box(farX, farY, s, s);
        for (Box b : new Box[]{bubble, far, new Box(nearX, farY, s, s), new Box(farX, nearY, s, s), new Box(nearX, nearY, s, s)}) {
            Box extra = card ? card(b, w, h, gap, a) : beside(b, w, h, gap, a);
            if (!b.covers(px, py, margin) && (w == 0 || !extra.covers(px, py, margin))) return b;
        }
        return far;
    }
}

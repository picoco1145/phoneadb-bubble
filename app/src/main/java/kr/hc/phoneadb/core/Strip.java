package kr.hc.phoneadb.core;

/** 끌어서 끄는 띠. 끌기 한 번마다 새로 만든다. */
public final class Strip {
    public final Place.Box box;
    /** 띠 밖에 있어 본 적이 있는지. 띠 안에서 시작한 끌기는 한 번 나가야 센다. */
    private boolean armed;
    private boolean in;

    /** @param height 내비게이션 막대 자리를 뺀 높이
     *  @param startY 끌기를 시작한 손가락의 자리 */
    public Strip(Place.Area a, int height, float startY) {
        int top = a.h - a.bottom - height;
        box = new Place.Box(0, top, a.w, a.h - top);
        move(startY);
    }

    /** 손가락이 움직였다. 들어왔거나 나갔으면 true */
    public boolean move(float y) {
        boolean inside = y >= box.y;
        if (!inside) armed = true;
        boolean before = in;
        in = inside && armed;
        return in != before;
    }

    /** 지금 놓으면 끄는지 */
    public boolean in() { return in; }
}

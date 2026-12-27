package kr.hc.phoneadb.core;

/** 봇이 일하는 동안 문구 위에 보여 줄, 시킨 말. 잘못 알아들은 것을 바로 알아차리게 한다. */
public final class Asked {
    private String text = "";

    /** @param working 이미 일하는 중인지. 그때 들린 말은 지금 하는 일을 시킨 말이 아니므로 바꾸지 않는다. */
    public void sent(String said, boolean working) {
        if (!working) text = said;
    }

    /** @param busy 보내는 중이거나 일하는 중인지. 끝났으면 지워서, 맥에서 시킨 다음 일에 붙지 않게 한다. */
    public void see(boolean busy) {
        if (!busy) text = "";
    }

    public String text() { return text; }
}

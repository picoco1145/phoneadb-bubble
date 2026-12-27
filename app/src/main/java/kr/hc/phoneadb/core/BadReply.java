package kr.hc.phoneadb.core;

/** 서버의 답이 약속한 형식이 아니다. */
public final class BadReply extends Exception {
    private static final long serialVersionUID = 1L;

    public BadReply(String why) { super(why); }
}

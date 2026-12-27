package kr.hc.phoneadb;

/** 소리가 들어오는 곳. 실제용은 마이크이고, 시험용은 지어낸 소리다. */
interface Sound {
    /** 0.1초 */
    int BEAT = 3200;

    int session();

    /** 0.1초 토막 하나를 채운다. 닫혔거나 읽지 못하면 false. 읽는 스레드에서 부른다. */
    boolean read(byte[] beat);

    /** 읽기를 멈추게 한다. 메인 스레드에서 부른다. */
    void stop();

    /** 읽는 스레드가 끝나면서 부른다. */
    void release();
}

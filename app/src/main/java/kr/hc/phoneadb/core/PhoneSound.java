package kr.hc.phoneadb.core;

/** 폰에서 소리가 이어지면 쉬고, 그치면 다시 듣는다. 0.1초마다 한 번 알려 준다. */
public final class PhoneSound {
    /** 이보다 크면 소리가 나는 것으로 본다. 단위는 mB(1/100 dB)이고, 실제 폰의 소리로 맞출 값이다. */
    private static final int LINE_MB = -8000;
    /** 측정값은 최근 0.5초를 모은 것이라 소리가 그친 뒤에도 0.5초쯤 남는다. */
    private static final int TAIL = 5;
    private static final int LONG = 5 + TAIL, CALM = 10;

    private int loud, calm;
    private boolean rest;

    public static boolean loud(int mb) { return mb > LINE_MB; }

    public void beat(boolean sound) {
        loud = sound ? loud + 1 : 0;
        calm = sound ? 0 : calm + 1;
        if (loud > LONG) rest = true;
        else if (calm >= CALM) rest = false;
    }

    public boolean rest() { return rest; }
}

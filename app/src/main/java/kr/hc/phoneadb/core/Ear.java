package kr.hc.phoneadb.core;

import java.util.ArrayDeque;

/** 0.1초 토막의 크기로 말의 시작과 끝을 가른다. 시간은 토막 수로 센다. */
public final class Ear {
    /** START 와 END 는 지금 토막에서 말이 시작됐거나 끝났다는 뜻이고, MORE 는 말이 이어진다는 뜻이다. */
    public enum Did { NOTHING, START, MORE, END }

    private static final int BEFORE = 8, WINDOW = 3, NEED = 2, QUIET = 9, LONG = 90, LONG_QUIET = 3, MAX = 110, AFTER_SOUND = 5;
    private static final double TIMES = 2.5, UP = 0.02, DOWN = 0.3;
    private static final int LOWEST = 30;

    private final ArrayDeque<byte[]> before = new ArrayDeque<>();
    private final ArrayDeque<Integer> beforeSizes = new ArrayDeque<>();
    private double noise = LOWEST / TIMES;
    /** 최근 세 토막이 기준을 넘었는지. 가장 새것이 1의 자리다. */
    private int recent;
    private int quiet, blocked;
    private boolean voice;
    private Say say;

    /** 모두 0일 때만 0이다. */
    public static int rms(byte[] b, int n) {
        double sum = 0;
        for (int i = 0; i + 1 < n; i += 2) {
            int v = b[i + 1] << 8 | b[i] & 0xff;
            sum += v * v;
        }
        return (int) Math.ceil(Math.sqrt(sum / Math.max(1, n / 2)));
    }

    /** @param loud 이 토막 동안 폰에서 소리가 났다 */
    public Did beat(byte[] pcm, int rms, boolean loud) {
        boolean over = rms > line();
        if (!over) noise += (rms - noise) * (rms > noise ? UP : DOWN);
        quiet = over ? 0 : quiet + 1;
        voice = over && speaking();
        blocked = loud ? AFTER_SOUND + 1 : Math.max(0, blocked - 1);
        if (say != null) {
            say.add(pcm, rms);
            int n = say.pcm().size();
            if (quiet < (n >= LONG ? LONG_QUIET : QUIET) && n < MAX) return say.dropped ? Did.NOTHING : Did.MORE;
            boolean dropped = say.dropped;
            if (!dropped) say.ended = true;
            finish();
            return dropped ? Did.NOTHING : Did.END;
        }
        if (loud) forget();
        else remember(pcm, rms);
        recent = (recent << 1 | (over && blocked == 0 ? 1 : 0)) & (1 << WINDOW) - 1;
        if (Integer.bitCount(recent) < NEED) return Did.NOTHING;
        say = new Say();
        while (!before.isEmpty()) say.add(before.remove(), beforeSizes.remove());
        voice = true;
        return Did.START;
    }

    private void remember(byte[] pcm, int rms) {
        before.add(pcm);
        beforeSizes.add(rms);
        if (before.size() <= BEFORE) return;
        before.remove();
        beforeSizes.remove();
    }

    private void forget() {
        before.clear();
        beforeSizes.clear();
    }

    private void finish() {
        say = null;
        recent = 0;
    }

    /** 지금 듣는 말. START 와 MORE 뒤에만 쓴다. */
    public Say say() { return say; }

    public boolean speaking() { return say != null && !say.dropped; }

    /** 마지막 토막에 말소리가 있었는지 */
    public boolean voice() { return voice; }

    /** 듣던 말을 버린다. 아직 말하는 중이면 그 말이 끝날 때까지 새 말로 받지 않는다. */
    public void cut() {
        if (say == null) return;
        say.dropped = true;
        voice = false;
        if (quiet >= LONG_QUIET) finish();
    }

    /** 듣던 말을 여기서 끝맺는다. 아직 말하는 중이면 나머지는 새 말로 받지 않는다. */
    public void end() {
        if (!speaking()) return;
        say.ended = true;
        say = new Say();
        cut();
    }

    /** 녹음기를 닫았다. 앞소리는 다음 말과 이어지지 않으므로 버린다. 주변 소음은 기억한다. */
    public void reset() {
        finish();
        forget();
        quiet = blocked = 0;
        voice = false;
    }

    public int line() { return (int) Math.max(LOWEST, Math.round(noise * TIMES)); }

    /** 글이 하나도 없이 끝난 말은 소음으로 보고, 그 크기가 다시 말로 들리지 않게 한다. */
    public void unheard(Say s) { noise = Math.max(noise, s.low()); }
}

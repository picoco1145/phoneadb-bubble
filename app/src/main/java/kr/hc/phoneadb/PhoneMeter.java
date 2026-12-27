package kr.hc.phoneadb;

import android.media.audiofx.Visualizer;

/** 폰이 내는 소리의 크기를 잰다. 소리의 내용은 받지 않는다. */
final class PhoneMeter {
    /** 재지 못할 때의 값. 소리가 없는 것으로 다룬다. */
    static final int UNKNOWN = Integer.MIN_VALUE;

    private final Visualizer.MeasurementPeakRms m = new Visualizer.MeasurementPeakRms();
    private Visualizer v;
    private int last = UNKNOWN;
    private String error = "";

    PhoneMeter() {
        try {
            v = new Visualizer(0);
            v.setScalingMode(Visualizer.SCALING_MODE_AS_PLAYED);
            v.setMeasurementMode(Visualizer.MEASUREMENT_MODE_PEAK_RMS);
            check(v.setEnabled(true));
        } catch (RuntimeException e) {
            fail(e);
        }
    }

    private static void check(int code) {
        if (code != Visualizer.SUCCESS) throw new IllegalStateException("code " + code);
    }

    private void fail(RuntimeException e) {
        error = e.toString();
        last = UNKNOWN;
        close();
    }

    /** 단위는 mB(1/100 dB)다. */
    int read() {
        if (v == null) return UNKNOWN;
        try {
            check(v.getMeasurementPeakRms(m));
            last = m.mRms;
        } catch (RuntimeException e) {
            fail(e);
        }
        return last;
    }

    /** 점검용 글: 마지막 값이나 오류 */
    String say() { return error.isEmpty() ? last + "mB" : "error(" + error + ")"; }

    void close() {
        if (v != null) v.release();
        v = null;
    }
}

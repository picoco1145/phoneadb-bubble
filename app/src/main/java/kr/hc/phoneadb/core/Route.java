package kr.hc.phoneadb.core;

/** 말 하나를 어느 인식기에 넣을지 정한다. */
public final class Route {
    /** 구글 인식기, 기기 안 인식기, 더 넣을 곳 없음 */
    public enum To { GOOGLE, DEVICE, NONE }

    /** 밀린 소리가 이보다 많으면 구글은 자주 못 알아듣는다. */
    private static final int LATE = 15;

    private boolean google, device;

    public Route(boolean google, boolean device) {
        this.google = google;
        this.device = device;
    }

    /** 말하는 동안 실시간으로 넣는지. 아니면 말이 끝난 뒤 한꺼번에 넣는다. */
    public static boolean live(To to) { return to == To.GOOGLE; }

    public To next(Say s) {
        if (s.repeat) {
            s.repeat = false;
            return s.last;
        }
        s.last = pick(s);
        if (s.last == To.GOOGLE) s.google++;
        if (s.last == To.DEVICE) s.device++;
        return s.last;
    }

    private To pick(Say s) {
        if (device) {
            if (s.device > 0) return To.NONE;
            return google && s.google == 0 && s.pcm().size() <= LATE ? To.GOOGLE : To.DEVICE;
        }
        return google && s.google < 2 ? To.GOOGLE : To.NONE;
    }

    /** @param code SpeechRecognizer 의 오류 번호. 빈 글이나 시간 초과는 0 */
    public void failed(Say s, int code) {
        if (code == 9 || code == 12 || code == 13) {            // 권한이나 언어 때문에 거절했다
            if (s.last == To.GOOGLE) google = false;
            else device = false;
        } else if ((code == 8 || code == 10 || code == 11) && !s.repeated) {   // 바쁘거나 끊겼다
            s.repeat = s.repeated = true;
        }
    }

    public boolean usable() { return google || device; }
}

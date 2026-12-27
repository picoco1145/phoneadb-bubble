package kr.hc.phoneadb.core;

/** 알아들은 말을 이어 붙이고, 언제 보낼지 정한다. 0.1초마다 한 번 알려 준다. */
public final class Talk {
    private static final int WAIT = 15;

    private String said = "", partial = "";
    private int quiet;
    private boolean hurry;

    /** @param voice 이 토막에 말소리가 있었다 */
    public void beat(boolean voice) { quiet = voice ? 0 : quiet + 1; }

    /** 듣는 중인 글 */
    public void partial(String text) { partial = text; }

    /** 말 하나를 다 알아들었다. */
    public void said(String text) {
        said = join(said, text);
        partial = "";
    }

    private static String join(String a, String b) { return a.isEmpty() || b.isEmpty() ? a + b : a + " " + b; }

    /** 화면에 보일 한 줄 */
    public String line() { return join(said, partial); }

    /** @param busy 새 말이나 인식이 진행 중이다 */
    public boolean ready(boolean busy) {
        if (busy) return false;
        if (said.isEmpty()) hurry = false;          // 바로 보내려던 말을 알아듣지 못했다
        return !said.isEmpty() && (hurry || quiet >= WAIT);
    }

    /** 바로 보내기를 눌렀다. 1.5초를 기다리지 않는다. */
    public void hurry() { hurry = true; }

    /** 바로 보내기를 눌렀고 아직 보내지 않았는지 */
    public boolean hurrying() { return hurry; }

    public String take() {
        String all = said;
        said = "";
        hurry = false;
        return all;
    }

    public void drop() {
        said = partial = "";
        hurry = false;
    }

    /** 1.5초를 처음부터 다시 센다. */
    public void again() { quiet = 0; }
}

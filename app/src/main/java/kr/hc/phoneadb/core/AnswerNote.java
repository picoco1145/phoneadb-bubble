package kr.hc.phoneadb.core;

/** 확인에 답한 뒤 사용자에게 알릴 말 */
public final class AnswerNote {
    private AnswerNote() { }

    /**
     * @param r    서버의 답. 못 받았으면 null
     * @param lost 답을 못 받은 앞 시도가 있었다. 그러면 409 는 그 시도가 이미 처리됐다는 뜻일 수 있다.
     * @return 잘 전달됐으면 null
     */
    public static String of(Net.Reply r, boolean lost) {
        if (r == null) return "답을 보내지 못했습니다. 다시 눌러 주세요.";
        if (r.ok()) return null;
        return lost && r.code == 409 ? "답이 전달됐는지 확인하지 못했습니다. 진행 상황을 확인해 주세요." : r.error();
    }
}

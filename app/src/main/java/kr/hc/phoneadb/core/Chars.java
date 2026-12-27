package kr.hc.phoneadb.core;

/** 화면에 보이지 않으면서 뜻이나 순서를 바꾸는 글자를 가려낸다. */
final class Chars {
    private Chars() { }

    private static final int JOINER = 0x200d;

    static boolean hasControl(String s) {
        int[] all = s.codePoints().toArray();
        for (int i = 0; i < all.length; i++) {
            if (all[i] == JOINER ? !joinsEmoji(all, i) : hidden(all[i])) return true;
        }
        return false;
    }

    private static boolean hidden(int c) {
        switch (Character.getType(c)) {
            case Character.CONTROL:
            case Character.FORMAT:                  // 폭 없는 빈칸, 글자 방향 바꾸기, 태그 문자
            case Character.LINE_SEPARATOR:
            case Character.PARAGRAPH_SEPARATOR:
            case Character.SURROGATE:
                return true;
            default:                                // 빈 한글 자모와, 이모지용(fe0e, fe0f)이 아닌 모양 선택 문자
                return c == 0x034f || c == 0x115f || c == 0x1160 || c == 0x3164 || c == 0xffa0 || c == 0x17b4 || c == 0x17b5
                        || c >= 0x180b && c <= 0x180f || c >= 0xfe00 && c <= 0xfe0d || c >= 0xe0000 && c <= 0xe0fff;
        }
    }

    /** 가족 이모지처럼 이모지 둘을 잇는 데 쓰였는지 */
    private static boolean joinsEmoji(int[] all, int i) {
        return i > 0 && i + 1 < all.length && (emoji(all[i - 1]) || all[i - 1] == 0xfe0f) && emoji(all[i + 1]);
    }

    private static boolean emoji(int c) { return Character.getType(c) == Character.OTHER_SYMBOL || c >= 0x1f000 && c <= 0x1faff; }
}

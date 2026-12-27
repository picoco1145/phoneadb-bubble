package kr.hc.phoneadb.core;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** 입력기가 받은 글. 넣을 수 없으면 refused 에 이유만 남긴다. */
public final class TypeText {
    public static final int MAX = 2000;

    public final String text, refused;
    public final int count;

    private TypeText(String text, String refused) {
        this.text = text;
        this.refused = refused;
        count = text == null ? 0 : text.codePointCount(0, text.length());
    }

    public static TypeText decode(String b64) {
        if (b64 == null || b64.isEmpty()) return new TypeText(null, "empty");
        String s;
        try {
            s = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Base64.getDecoder().decode(b64))).toString();
        } catch (IllegalArgumentException e) {
            return new TypeText(null, "bad-base64");
        } catch (CharacterCodingException e) {
            return new TypeText(null, "bad-utf8");
        }
        if (Chars.hasControl(s)) return new TypeText(null, "control-char");
        TypeText t = new TypeText(s, null);
        return t.count > MAX ? new TypeText(null, "too-long") : t;
    }

    /** EditorInfo.inputType 을 보고 넣으면 안 되는 칸이면 이유를, 넣어도 되면 null 을 돌려준다. */
    public static String refuseField(int inputType) {
        int kind = inputType & 0xf, variation = inputType & 0xff0;
        if (inputType == 0) return "no-field";
        boolean password = kind == 1 && (variation == 0x80 || variation == 0x90 || variation == 0xe0)
                || kind == 2 && variation == 0x10;
        return password ? "password" : null;
    }
}

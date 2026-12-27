package kr.hc.phoneadb.core;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

/** 허용할 때 지문 열쇠로 서명하는 글. 서버가 같은 글을 만들어 대조한다. */
public final class AllowText {
    private AllowText() { }

    /** 줄바꿈이나 보이지 않는 제어 문자가 든 값은 받지 않는다. */
    public static String build(String device, String id, String risk, String what) {
        for (String v : new String[]{device, id, risk, what}) {
            if (v == null || v.isEmpty() || Chars.hasControl(v)) throw new IllegalArgumentException("서명할 수 없는 값");
        }
        return String.join("\n", "phoneadb-allow-v1", device, id, risk, what);
    }

    /** 서버가 쓰는 기기 이름. 모르는 기기는 빈 글이다. */
    public static String device(String model) {
        if (model == null) return "";
        if (model.startsWith("SM-G960")) return "s9";
        if (model.startsWith("SM-S911") || model.startsWith("SM-S916") || model.startsWith("SM-S918")) return "s23";
        return "";
    }

    /** 공개 열쇠의 짧은 이름: DER 의 sha256 앞 8자리 */
    public static String keyName(byte[] der) {
        try {
            byte[] h = MessageDigest.getInstance("SHA-256").digest(der);
            return String.format("%02x%02x%02x%02x", h[0], h[1], h[2], h[3]);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}

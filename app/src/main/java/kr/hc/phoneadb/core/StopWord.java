package kr.hc.phoneadb.core;

import java.util.regex.Pattern;

/** 멈추라는 말만 있는지 본다. 다른 말이 섞이면 보통 요청이다. */
public final class StopWord {
    private static final String PLEASE = "(?:\\s*(?:줘|주세요|주십시오))?요?";
    private static final Pattern ONLY = Pattern.compile("(?:(?:멈춰" + PLEASE + "|멈추세요|멈추십시오"
            + "|(?:그만|중단|정지|스톱|스탑)(?:해" + PLEASE + "|하세요|하십시오|요)?)[\\s.,!?~…]*)+");

    private StopWord() { }

    public static boolean only(String said) { return ONLY.matcher(said.trim()).matches(); }
}

package kr.hc.phoneadb.core;

import java.util.regex.Pattern;

/** 마이크를 켜거나 끄라는 말만 있는지 본다. 다른 말이 섞이면 보통 요청이다. */
public enum MicWord {
    NONE, ON, OFF;

    private static final Pattern ONLY_ON = only("켜"), ONLY_OFF = only("꺼|끄자|끄세요"), EITHER = only("커|껴");

    private static Pattern only(String verb) {
        return Pattern.compile("(?:(?:어|음|자|이제|다시|그만)*(?:마이크|듣기)(?:로|를|좀|이제|다시|그만)*(?:" + verb + ")(?:줘|주세요|라)?요?)+");
    }

    /** @param waiting 켜라는 말만 기다리는 중인지. 인식기가 켜와 꺼를 "커"로 적으면 지금과 반대로 바꾸라는 말로 본다. */
    public static MicWord of(String said, boolean waiting) {
        String s = said.replaceAll("[\\s.,!?~…]", "");
        if (ONLY_ON.matcher(s).matches()) return ON;
        if (ONLY_OFF.matcher(s).matches()) return OFF;
        return !EITHER.matcher(s).matches() ? NONE : waiting ? ON : OFF;
    }
}

package kr.hc.phoneadb;

import android.content.ComponentName;

/** 실제로 쓰는 앱의 소리와 인식기 */
final class Parts {
    static final ComponentName GOOGLE = new ComponentName("com.google.android.tts",
            "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService");
    static final ComponentName DEVICE = new ComponentName("com.google.android.as",
            "com.google.android.apps.miphone.aiai.app.AiAiSpeechRecognitionService");

    private Parts() { }

    static Sound sound() { return new Mic(); }
}

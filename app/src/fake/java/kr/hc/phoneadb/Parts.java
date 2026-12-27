package kr.hc.phoneadb;

import android.content.ComponentName;

/** 시험용 앱의 소리와 인식기. 마이크를 켜지 않고, 실제 인식기를 쓰지 않는다. */
final class Parts {
    static final ComponentName GOOGLE = new ComponentName("kr.hc.phoneadb", "kr.hc.phoneadb.FakeGoogle");
    static final ComponentName DEVICE = new ComponentName("kr.hc.phoneadb", "kr.hc.phoneadb.FakeDevice");

    private Parts() { }

    static Sound sound() { return new FakeSound(); }
}

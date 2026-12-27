package kr.hc.phoneadb;

public final class FakeGoogle extends FakeRecognition {
    static volatile String mode = "ok";

    @Override String mode() { return mode; }
}

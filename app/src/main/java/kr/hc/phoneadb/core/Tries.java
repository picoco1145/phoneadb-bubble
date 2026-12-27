package kr.hc.phoneadb.core;

import java.io.IOException;
import java.util.function.BooleanSupplier;

/** 여러 번 보내도 결과가 같은 요청을 답을 받을 때까지 세 번 보낸다. */
public final class Tries {
    public interface Call { Net.Reply go() throws IOException; }

    /** 끝내 답을 못 받았으면 null */
    public final Net.Reply reply;
    /** 답을 못 받은 시도가 있었다. 서버는 그때 이미 처리했을 수 있다. */
    public final boolean lost;

    private Tries(Net.Reply reply, boolean lost) {
        this.reply = reply;
        this.lost = lost;
    }

    /** @param still 아직 보낼 뜻이 있는지. 보내기 직전마다 묻는다. */
    public static Tries run(Call call, BooleanSupplier still, long pauseMs) {
        boolean lost = false;
        for (int i = 0; i < 3; i++) {
            try {
                if (i > 0) Thread.sleep(pauseMs);
                if (!still.getAsBoolean()) break;
                return new Tries(call.go(), lost);
            } catch (IOException e) {
                lost = true;
            } catch (InterruptedException e) {
                break;
            }
        }
        return new Tries(null, lost);
    }
}

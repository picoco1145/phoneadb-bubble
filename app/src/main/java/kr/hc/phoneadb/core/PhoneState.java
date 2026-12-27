package kr.hc.phoneadb.core;

import java.util.List;
import java.util.Map;

/** GET /api/phone/state 의 답. */
public final class PhoneState {
    public static final class Confirm {
        public final String id, what, risk, riskKo, app, device;
        public final int left;
        public final boolean finger;

        Confirm(Map<?, ?> m) throws BadReply {
            id = str(m, "id");
            what = str(m, "what");
            risk = str(m, "risk");
            riskKo = str(m, "risk_ko");
            app = str(m, "app");
            device = str(m, "device");
            Object n = m.get("left");
            if (!(n instanceof Double)) throw new BadReply("left");
            left = ((Double) n).intValue();
            finger = Boolean.TRUE.equals(m.get("finger"));
        }
    }

    public static final class Result {
        public final String id, text;

        Result(Map<?, ?> m) throws BadReply {
            id = str(m, "id");
            text = str(m, "text");
        }
    }

    public final String bot;
    public final boolean working, stop;
    /** 가장 최근 단계. 없으면 null */
    public final String lastStep;
    public final Confirm confirm;
    public final Result result;

    private PhoneState(Map<?, ?> m) throws BadReply {
        if (!Boolean.TRUE.equals(m.get("ok"))) throw new BadReply("ok");
        bot = str(m, "bot");
        working = Boolean.TRUE.equals(m.get("working"));
        stop = Boolean.TRUE.equals(m.get("stop"));
        if (!(m.get("steps") instanceof List)) throw new BadReply("steps");
        List<?> steps = (List<?>) m.get("steps");
        lastStep = steps.isEmpty() ? null : str(map(steps.get(steps.size() - 1)), "text");
        confirm = m.get("confirm") == null ? null : new Confirm(map(m.get("confirm")));
        result = m.get("result") == null ? null : new Result(map(m.get("result")));
    }

    public static PhoneState parse(String body) throws BadReply { return new PhoneState(map(Json.parse(body))); }

    static Map<?, ?> map(Object v) throws BadReply {
        if (v instanceof Map) return (Map<?, ?>) v;
        throw new BadReply("객체가 아님");
    }

    static String str(Map<?, ?> m, String key) throws BadReply {
        Object v = m.get(key);
        if (v instanceof String) return (String) v;
        throw new BadReply(key);
    }
}

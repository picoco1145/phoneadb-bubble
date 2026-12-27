package kr.hc.phoneadb.core;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** GET /api/phone/history 의 답. 오래된 말부터 담는다. */
public final class History {
    public static final class Item {
        public final String id, text;
        /** 사용자가 한 말이면 true, 봇의 답이면 false */
        public final boolean mine;
        /** 봇이 일하는 도중에 말풍선이 받아쓴 말 */
        public final boolean heard;
        private final long at;

        Item(Map<?, ?> m) throws BadReply {
            id = PhoneState.str(m, "id");
            text = PhoneState.str(m, "text");
            if (!(m.get("mine") instanceof Boolean)) throw new BadReply("mine");
            mine = (Boolean) m.get("mine");
            heard = Boolean.TRUE.equals(m.get("heard"));
            if (!(m.get("at") instanceof Double)) throw new BadReply("at");
            at = ((Double) m.get("at")).longValue();
        }

        boolean same(Item i) { return id.equals(i.id) && text.equals(i.text) && mine == i.mine && heard == i.heard && at == i.at; }

        public String day(ZoneId zone) { return when(zone, "M월 d일 EEEE"); }

        public String time(ZoneId zone) { return when(zone, "a h:mm"); }

        private String when(ZoneId zone, String form) {
            return DateTimeFormatter.ofPattern(form, Locale.KOREAN).format(ZonedDateTime.ofInstant(Instant.ofEpochSecond(at), zone));
        }
    }

    public final List<Item> items = new ArrayList<>();
    /** 이보다 앞의 대화가 더 있다. */
    public final boolean more;

    private History(Map<?, ?> m) throws BadReply {
        if (!Boolean.TRUE.equals(m.get("ok"))) throw new BadReply("ok");
        if (!(m.get("items") instanceof List)) throw new BadReply("items");
        for (Object v : (List<?>) m.get("items")) items.add(new Item(PhoneState.map(v)));
        more = Boolean.TRUE.equals(m.get("more")) && !items.isEmpty();
    }

    public static History parse(String body) throws BadReply { return new History(PhoneState.map(Json.parse(body))); }

    /** before 보다 앞의 대화를 읽는 주소. null 이면 가장 최근 대화다. */
    public static String path(Item before) { return "/api/phone/history" + (before == null ? "" : "?before=" + before.id); }
}

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import kr.hc.phoneadb.core.AllowText;
import kr.hc.phoneadb.core.AnswerNote;
import kr.hc.phoneadb.core.BadReply;
import kr.hc.phoneadb.core.Chat;
import kr.hc.phoneadb.core.History;
import kr.hc.phoneadb.core.Json;
import kr.hc.phoneadb.core.KeyGate;
import kr.hc.phoneadb.core.Link;
import kr.hc.phoneadb.core.Net;
import kr.hc.phoneadb.core.Notice.Wait;
import kr.hc.phoneadb.core.Outbox;
import kr.hc.phoneadb.core.Pace;
import kr.hc.phoneadb.core.PhoneState;
import kr.hc.phoneadb.core.Place;
import kr.hc.phoneadb.core.Screen;
import kr.hc.phoneadb.core.Tries;
import kr.hc.phoneadb.core.TypeText;
import kr.hc.phoneadb.core.Watch;

/** 앱의 순수 로직 시험. 인자로 가짜 서버의 포트를 받는다. */
public class CoreTest {
    interface Body { void run() throws Exception; }

    static int passed, failed;

    static void test(String name, Body body) {
        try {
            body.run();
            passed++;
        } catch (Throwable e) {
            failed++;
            System.out.println("실패: " + name + " - " + e);
            for (StackTraceElement s : e.getStackTrace()) {
                if (s.getClassName().startsWith("CoreTest")) { System.out.println("    " + s); break; }
            }
        }
    }

    static void eq(Object want, Object got) {
        if (!Objects.equals(want, got)) throw new AssertionError("기대 " + want + ", 실제 " + got);
    }

    static void yes(boolean b) { eq(true, b); }

    static void no(boolean b) { eq(false, b); }

    static <T extends Throwable> void fails(Class<T> type, Body body) throws Exception {
        try {
            body.run();
        } catch (Throwable e) {
            if (type.isInstance(e)) return;
            throw new AssertionError("다른 오류: " + e);
        }
        throw new AssertionError(type.getSimpleName() + " 가 나야 한다");
    }

    static String b64(String s) { return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)); }

    static final String CARD = "{\"id\":\"c1\",\"what\":\"\\\"보내기\\\" 누르기\",\"risk\":\"send\",\"risk_ko\":\"보내기\","
            + "\"app\":\"com.example.app\",\"device\":\"s9\",\"left\":118,\"finger\":true}";

    static String state(String bot, String steps, boolean stop, String confirm, String result) {
        return "{\"ok\":true,\"bot\":\"" + bot + "\",\"working\":" + bot.equals("working") + ",\"steps\":" + steps
                + ",\"stop\":" + stop + ",\"confirm\":" + confirm + ",\"result\":" + result + "}";
    }

    static PhoneState st(String bot, String steps, boolean stop, String confirm, String result) throws BadReply {
        return PhoneState.parse(state(bot, steps, stop, confirm, result));
    }

    public static void main(String[] args) throws Exception {
        json();
        phoneState();
        allowText();
        typeText();
        outbox();
        paceAndLink();
        place();
        screen();
        reviewed();
        retries();
        HearTest.run();
        NoticeTest.run();
        history();
        chat();
        watch();
        wire(Integer.parseInt(args[0]));
        System.out.println("자바 시험 " + passed + "개 통과, " + failed + "개 실패");
        System.exit(failed == 0 ? 0 : 1);
    }

    static void json() {
        test("JSON 값을 모두 읽는다", () -> {
            Map<?, ?> m = (Map<?, ?>) Json.parse(" {\"a\":[1,-2.5e1,true,false,null],\"b\":{\"c\":\"\\uac00\\n\\\"\\\\\\/\"}} ");
            eq(java.util.Arrays.asList(1.0, -25.0, true, false, null), m.get("a"));
            eq("가\n\"\\/", ((Map<?, ?>) m.get("b")).get("c"));
            eq(List.of(), Json.parse("[]"));
            eq(Map.of(), Json.parse("{}"));
        });
        test("깨진 JSON은 거절한다", () -> {
            for (String s : new String[]{"", "{", "[1,]", "{\"a\"}", "{\"a\":1,}", "nul", "\"가", "\"\\x\"", "\"\\u12\"", "1 2", "{} x", "-", "<html>", "\"\n\""}) {
                fails(BadReply.class, () -> Json.parse(s));
            }
            fails(BadReply.class, () -> Json.parse("[".repeat(5000)));
        });
        test("글을 JSON으로 적었다가 그대로 되읽는다", () -> {
            String s = "따옴표\" 역슬래시\\ 줄\n탭\t 널\u0000 이모지😀 \u2028";
            eq(s, Json.parse(Json.quote(s)));
        });
        test("객체를 순서대로 적는다", () ->
                eq("{\"id\":\"c1\",\"allow\":true,\"n\":3}", Json.object("id", "c1", "allow", true, "n", 3)));
    }

    static void phoneState() {
        test("상태를 읽는다", () -> {
            PhoneState s = st("working", "[{\"text\":\"계산기 여는 중\",\"at\":1766600000}]", false, CARD, "{\"id\":\"r1\",\"text\":\"끝\",\"at\":1}");
            yes(s.working);
            eq("계산기 여는 중", s.lastStep);
            eq("c1", s.confirm.id);
            eq("\"보내기\" 누르기", s.confirm.what);
            eq("보내기", s.confirm.riskKo);
            eq("s9", s.confirm.device);
            eq(118, s.confirm.left);
            yes(s.confirm.finger);
            eq("r1", s.result.id);
            eq("끝", s.result.text);
        });
        test("비어 있는 상태를 읽는다", () -> {
            PhoneState s = st("ready", "[]", true, "null", "null");
            no(s.working);
            yes(s.stop);
            eq(null, s.lastStep);
            eq(null, s.confirm);
            eq(null, s.result);
        });
        test("아직 고치지 않은 서버의 확인에는 finger가 없다", () ->
                no(st("working", "[]", false, CARD.replace(",\"finger\":true", ""), "null").confirm.finger));
        test("형식이 틀린 상태는 거절한다", () -> {
            for (String s : new String[]{"[]", "{}", "{\"ok\":false,\"error\":\"x\"}", state("working", "3", false, "null", "null"),
                    state("ready", "[]", false, "{\"id\":\"c1\"}", "null"), state("ready", "[]", false, "null", "{\"id\":1,\"text\":\"a\"}"),
                    state("ready", "[]", false, CARD.replace("118", "\"118\""), "null")}) {
                fails(BadReply.class, () -> PhoneState.parse(s));
            }
        });
    }

    static void allowText() {
        test("서명할 글은 다섯 줄이고 끝에 줄바꿈이 없다", () ->
                eq("phoneadb-allow-v1\ns9\nc1\nsend\n\"보내기\" 누르기", AllowText.build("s9", "c1", "send", "\"보내기\" 누르기")));
        test("줄바꿈이 든 값이나 빈 값에는 서명하지 않는다", () -> {
            for (String bad : new String[]{"가\n나", "가\r나", "", null}) {
                fails(IllegalArgumentException.class, () -> AllowText.build("s9", "c1", "send", bad));
                fails(IllegalArgumentException.class, () -> AllowText.build(bad, "c1", "send", "가"));
                fails(IllegalArgumentException.class, () -> AllowText.build("s9", bad, "send", "가"));
                fails(IllegalArgumentException.class, () -> AllowText.build("s9", "c1", bad, "가"));
            }
        });
        test("화면에서 다르게 보일 수 있는 제어 문자가 든 내용에는 서명하지 않는다", () -> {
            for (String bad : new String[]{"가\u0000", "가\u202e나", "가\u2066나", "가\u2028나", "가\u200e"}) {
                fails(IllegalArgumentException.class, () -> AllowText.build("s9", "c1", "send", bad));
            }
        });
        test("모델 이름으로 기기를 정한다", () -> {
            eq("s9", AllowText.device("SM-G960N"));
            eq("s23", AllowText.device("SM-S911N"));
            eq("s23", AllowText.device("SM-S918N"));
            eq("", AllowText.device("SM-S908N"));
            eq("", AllowText.device(null));
        });
    }

    static void typeText() {
        test("한글과 이모지를 그대로 푼다", () -> {
            TypeText t = TypeText.decode(b64("안녕하세요 가힣ㄱ 😀 abc"));
            eq("안녕하세요 가힣ㄱ 😀 abc", t.text);
            eq(15, t.count);
            eq(null, t.refused);
        });
        test("넣을 수 없는 글은 이유를 돌려주고 글을 남기지 않는다", () -> {
            String[][] cases = {{null, "empty"}, {"", "empty"}, {"!!!", "bad-base64"}, {b64("가\n나"), "control-char"},
                    {b64("가\r"), "control-char"}, {b64("가\t나"), "control-char"}, {b64("가\u0000"), "control-char"}, {b64("가\u007f"), "control-char"},
                    {b64("가\u0085"), "control-char"}, {b64("가\u2028나"), "control-char"}, {b64("가\u2029나"), "control-char"},
                    {b64("가\u202e나"), "control-char"}, {b64("가".repeat(2001)), "too-long"},
                    {Base64.getEncoder().encodeToString(new byte[]{(byte) 0xff, 0x41}), "bad-utf8"}};
            for (String[] c : cases) {
                TypeText t = TypeText.decode(c[0]);
                eq(c[1], t.refused);
                eq(null, t.text);
                eq(0, t.count);
            }
        });
        test("비밀번호 칸과 글칸이 아닌 곳은 거절한다", () -> {
            eq(null, TypeText.refuseField(0x1));
            eq(null, TypeText.refuseField(0x1 | 0x20000));
            eq(null, TypeText.refuseField(0x1 | 0x40));
            eq(null, TypeText.refuseField(0x2));
            eq("password", TypeText.refuseField(0x1 | 0x80));
            eq("password", TypeText.refuseField(0x1 | 0x90));
            eq("password", TypeText.refuseField(0x1 | 0xe0));
            eq("password", TypeText.refuseField(0x1 | 0x80 | 0x80000));
            eq("password", TypeText.refuseField(0x2 | 0x10));
            eq("no-field", TypeText.refuseField(0));
        });
    }

    static Outbox sent() {
        Outbox o = new Outbox();
        o.put("가", false, "r1", 0);
        yes(o.begin(0));
        return o;
    }

    static void freshRid(Outbox o) {
        yes(o.failed());
        o.retry(100);
        yes(o.begin(100));
        eq("가", o.text());
        no(o.rid().isEmpty());
        no("r1".equals(o.rid()));
        yes(o.rid().length() <= 64);
    }

    static void outbox() {
        test("보내는 동안에는 다른 요청을 받지 않는다", () -> {
            Outbox o = new Outbox();
            yes(o.put("가", false, "r1", 0));
            no(o.put("나", false, "r2", 1));
            eq("가", o.text());
        });
        test("답을 기다리는 동안 다시 보내지 않는다", () -> {
            Outbox o = new Outbox();
            o.put("가", false, "r1", 0);
            yes(o.begin(0));
            no(o.begin(1));
            no(o.begin(100_000));
        });
        test("전달되면 비운다. 이미 받은 요청이라는 답도 전달이다", () -> {
            for (String body : new String[]{"{\"ok\":true}", "{\"ok\":true,\"dup\":true}"}) {
                Outbox o = new Outbox();
                o.put("가", false, "r1", 0);
                o.begin(0);
                o.reply(200, body, 10);
                yes(o.empty());
            }
        });
        test("연결이 끊기면 같은 rid로 잠시 다시 보내고, 1분이 지나면 알린다", () -> {
            Outbox o = new Outbox();
            o.put("가", false, "r1", 0);
            o.begin(0);
            o.lost(100);
            no(o.begin(200));
            yes(o.begin(100 + Outbox.RETRY_MS));
            eq("r1", o.rid());
            o.lost(Outbox.GIVE_UP_MS);
            no(o.begin(Outbox.GIVE_UP_MS * 2));
            yes(o.failed());
            eq("가", o.text());
            yes(o.reason().contains("연결"));
        });
        test("다시 보내기는 같은 rid를 쓰고, 지우면 비운다", () -> {
            Outbox o = new Outbox();
            o.put("가", false, "r1", 0);
            o.begin(0);
            o.lost(Outbox.GIVE_UP_MS);
            o.retry(200_000);
            no(o.failed());
            yes(o.begin(200_000));
            eq("r1", o.rid());
            o.lost(200_000 + Outbox.GIVE_UP_MS);
            o.discard();
            yes(o.empty());
        });
        test("보내는 중인 요청은 지우지 못한다", () -> {
            Outbox o = new Outbox();
            o.put("가", false, "r1", 0);
            o.begin(0);
            o.discard();
            no(o.empty());
        });
        test("서버가 거절하면 다시 보내지 않고 이유를 보여 준다", () -> {
            Outbox o = new Outbox();
            o.put("가", false, "r1", 0);
            o.begin(0);
            o.reply(409, "{\"ok\":false,\"error\":\"폰adb 봇이 꺼져 있습니다.\"}", 10);
            yes(o.failed());
            no(o.begin(100_000));
            eq("폰adb 봇이 꺼져 있습니다.", o.reason());
        });
        test("서버가 400번대로 답한 뒤 다시 보내면 새 rid를 쓴다", () -> {
            for (int code : new int[]{400, 409, 499}) {
                Outbox o = sent();
                o.reply(code, "{\"ok\":false,\"error\":\"전달됐는지 확인하지 못했습니다.\"}", 10);
                freshRid(o);
            }
        });
        test("400번대 답은 저장하고 불러온 뒤에도 새 rid를 쓴다", () -> {
            Outbox o = sent();
            o.reply(409, "{\"ok\":false,\"error\":\"전달됐는지 확인하지 못했습니다.\"}", 10);
            Outbox again = Outbox.load(o.save());
            eq("전달됐는지 확인하지 못했습니다.", again.reason());
            freshRid(again);
        });
        test("400번대 답 뒤에 새로 만든 rid는 저장해도 바뀌지 않는다", () -> {
            Outbox o = sent();
            o.reply(409, "{}", 10);
            o.retry(20);
            Outbox again = Outbox.load(o.save());
            again.retry(30);
            no(o.rid().isEmpty());
            no("r1".equals(o.rid()));
            eq(o.rid(), again.rid());
        });
        test("전달됐는지 모르게 끝난 요청은 같은 rid로 다시 보낸다", () -> {
            Outbox lost = sent(), broken = sent(), odd = sent(), moved = sent();
            lost.lost(Outbox.GIVE_UP_MS);
            broken.reply(503, "{\"ok\":false}", Outbox.GIVE_UP_MS);
            odd.reply(200, "<html>", 10);
            moved.reply(302, "", 10);
            for (Outbox o : new Outbox[]{lost, broken, odd, moved, Outbox.load(lost.save()), Outbox.load(sent().save())}) {
                yes(o.failed());
                o.retry(100_000);
                yes(o.begin(100_000));
                eq("r1", o.rid());
            }
        });
        test("서버 오류와 알 수 없는 답은 전달로 치지 않는다", () -> {
            Outbox o = new Outbox();
            o.put("가", false, "r1", 0);
            o.begin(0);
            o.reply(502, "<html>", 10);
            no(o.empty());
            no(o.failed());
            o.begin(10 + Outbox.RETRY_MS);
            o.reply(200, "<html>", 5000);
            yes(o.failed());
        });
        test("앱이 다시 켜지면 보내던 요청을 조용히 버리거나 저절로 보내지 않는다", () -> {
            Outbox o = new Outbox();
            o.put("가\n\"나", false, "r1", 0);
            o.begin(0);
            Outbox again = Outbox.load(o.save());
            yes(again.failed());
            no(again.begin(1_000_000));
            eq("가\n\"나", again.text());
            eq("r1", again.rid());
            yes(Outbox.load(new Outbox().save()).empty());
            yes(Outbox.load(null).empty());
            yes(Outbox.load("깨짐").empty());
        });
    }

    static void paceAndLink() {
        test("일하면 1초, 쉬면 화면이 켜졌을 때만 15초마다 읽는다", () -> {
            eq(1000L, Pace.next(true, Wait.NO, true, 0));
            eq(1000L, Pace.next(true, Wait.NO, false, 0));
            eq(15000L, Pace.next(false, Wait.NO, true, 0));
            eq(-1L, Pace.next(false, Wait.NO, false, 0));
        });
        test("끊기면 화면이 켜진 동안만 다시 읽는다", () -> {
            eq(2000L, Pace.next(false, Wait.NO, true, 1));
            eq(5000L, Pace.next(true, Wait.NO, true, 3));
            eq(15000L, Pace.next(false, Wait.NO, true, 3));
            eq(-1L, Pace.next(true, Wait.NO, false, 3));
        });
        test("두 번 이어서 실패해야 끊긴 것으로 본다", () -> {
            Link l = new Link();
            no(l.down());
            l.fail();
            no(l.down());
            l.fail();
            yes(l.down());
            l.good();
            no(l.down());
            eq(0, l.fails());
        });
    }

    static boolean inside(Place.Box b, Place.Area a) {
        return b.x >= 0 && b.y >= a.top && b.x + b.w <= a.w && b.y + b.h <= a.h - a.bottom;
    }

    static void place() {
        Place.Area a = new Place.Area(1080, 2220, 72, 144);
        test("놓은 자리에서 가까운 가장자리에 붙는다", () -> {
            eq(new Place.Box(0, 500, 144, 144), Place.snap(300, 500, 144, a));
            eq(new Place.Box(936, 500, 144, 144), Place.snap(600, 500, 144, a));
            eq(new Place.Box(0, 72, 144, 144), Place.snap(-50, -80, 144, a));
            eq(new Place.Box(936, 1932, 144, 144), Place.snap(2000, 9000, 144, a));
        });
        test("한 줄 문구는 말풍선 옆에, 카드는 말풍선과 겹치지 않게 놓는다", () -> {
            for (int y : new int[]{72, 700, 1100, 1932}) {
                for (int x : new int[]{0, 936}) {
                    Place.Box b = new Place.Box(x, y, 144, 144);
                    for (Place.Box p : new Place.Box[]{Place.beside(b, 700, 120, 12, a), Place.card(b, 960, 700, 12, a)}) {
                        yes(inside(p, a));
                        no(p.overlaps(b));
                    }
                }
            }
        });
        test("비킬 필요가 없으면 움직이지 않는다", () -> {
            Place.Box b = new Place.Box(0, 500, 144, 144);
            eq(b, Place.avoid(540, 1500, 48, b, 0, 0, false, 12, a));
        });
        test("어느 자리를 누르더라도 말풍선과 카드가 비킨다", () -> {
            for (int px = 0; px < 1080; px += 90) {
                for (int py = 0; py < 2220; py += 60) {
                    for (int[] at : new int[][]{{0, 72}, {936, 1000}, {0, 1932}}) {
                        Place.Box b = new Place.Box(at[0], at[1], 144, 144);
                        Place.Box s = Place.avoid(px, py, 48, b, 700, 120, false, 12, a);
                        no(s.covers(px, py, 48));
                        no(Place.beside(s, 700, 120, 12, a).covers(px, py, 48));
                        Place.Box c = Place.avoid(px, py, 48, b, 960, Place.maxCard(a), true, 12, a);
                        no(c.covers(px, py, 48));
                        no(Place.card(c, 960, Place.maxCard(a), 12, a).covers(px, py, 48));
                    }
                }
            }
        });
        test("비킬 때는 먼 가장자리로 간다", () -> {
            eq(new Place.Box(936, 1932, 144, 144), Place.avoid(60, 140, 48, new Place.Box(0, 72, 144, 144), 0, 0, false, 12, a));
            eq(new Place.Box(0, 72, 144, 144), Place.avoid(1000, 2000, 48, new Place.Box(936, 1932, 144, 144), 0, 0, false, 12, a));
        });
    }

    static void screen() {
        Outbox none = new Outbox();
        test("쉬면 말풍선만 보인다", () -> {
            Screen s = Screen.of(st("ready", "[]", false, "null", "null"), false, none, "", "", false, "", "", false);
            eq(Screen.Kind.IDLE, s.kind);
            no(s.canStop);
        });
        test("일하면 마지막 단계와 중단을 보여 준다", () -> {
            Screen s = Screen.of(st("working", "[{\"text\":\"피자 누름\",\"at\":1}]", false, "null", "null"), false, none, "", "", false, "", "", false);
            eq(Screen.Kind.LINE, s.kind);
            eq("피자 누름", s.text);
            yes(s.canStop);
        });
        test("중단하면 멈추는 중이라고 알린다", () -> {
            Screen s = Screen.of(st("working", "[{\"text\":\"피자 누름\",\"at\":1}]", true, "null", "null"), false, none, "", "", false, "", "", false);
            yes(s.text.contains("멈추"));
            no(s.canStop);
        });
        test("보내는 동안과 봇이 시작하기 전에도 한 줄을 보여 준다", () -> {
            Outbox o = new Outbox();
            o.put("가", false, "r1", 0);
            eq(Screen.Kind.LINE, Screen.of(st("ready", "[]", false, "null", "null"), false, o, "", "", false, "", "", false).kind);
            eq(Screen.Kind.LINE, Screen.of(st("ready", "[]", false, "null", "null"), false, none, "", "", true, "", "", false).kind);
        });
        test("확인이 있으면 카드를, 답했으면 다시 보여 주지 않는다", () -> {
            PhoneState p = st("working", "[]", false, CARD, "null");
            eq(Screen.Kind.CONFIRM, Screen.of(p, false, none, "", "", false, "", "", false).kind);
            eq(Screen.Kind.LINE, Screen.of(p, false, none, "c1", "", false, "", "", false).kind);
        });
        test("결과는 닫을 때까지 보여 준다", () -> {
            PhoneState p = st("ready", "[]", false, "null", "{\"id\":\"r1\",\"text\":\"끝났습니다\",\"at\":1}");
            Screen s = Screen.of(p, false, none, "", "", false, "", "", false);
            eq(Screen.Kind.RESULT, s.kind);
            eq("끝났습니다", s.text);
            eq(Screen.Kind.IDLE, Screen.of(p, false, none, "", "r1", false, "", "", false).kind);
        });
        test("끊기면 지난 확인 카드를 보여 주지 않고 끊겼다고 알린다", () -> {
            Screen s = Screen.of(st("working", "[]", false, CARD, "null"), true, none, "", "", false, "", "", false);
            eq(Screen.Kind.LINE, s.kind);
            yes(s.text.contains("연결"));
            no(s.canStop);
            eq(Screen.Kind.LINE, Screen.of(null, true, none, "", "", false, "", "", false).kind);
            eq(Screen.Kind.IDLE, Screen.of(null, false, none, "", "", false, "", "", false).kind);
        });
        test("보내지 못한 요청이 있으면 먼저 알린다", () -> {
            Outbox o = Outbox.load("{\"text\":\"가\",\"rid\":\"r1\",\"reason\":\"\"}");
            Screen s = Screen.of(null, true, o, "", "", false, "", "", false);
            eq(Screen.Kind.UNSENT, s.kind);
            yes(s.text.contains("가"));
        });
        test("봇 창이 답을 기다리면 알린다", () ->
                eq(Screen.Kind.LINE, Screen.of(st("blocked", "[]", false, "null", "null"), false, none, "", "", false, "", "", false).kind));
    }

    /** 코드 검토에서 나온 문제들 */
    static void reviewed() {
        Place.Area wide = new Place.Area(2220, 1080, 72, 144);
        test("가로 화면의 카드는 쓸 수 있는 높이를 다 쓰고 어느 자리든 비킬 수 있다", () -> {
            eq(1080 - 72 - 144, Place.maxCard(wide));
            int w = Place.cardWidth(1260, 144, 12, 36, wide);
            yes(w >= 800);
            for (int px = 0; px < wide.w; px += 37) {
                for (int py = 0; py < wide.h; py += 37) {
                    for (int x : new int[]{0, wide.w - 144}) {
                        Place.Box b = Place.avoid(px, py, 36, new Place.Box(x, 400, 144, 144), w, Place.maxCard(wide), true, 12, wide);
                        Place.Box c = Place.card(b, w, Place.maxCard(wide), 12, wide);
                        no(b.covers(px, py, 36) || c.covers(px, py, 36) || b.overlaps(c));
                        yes(inside(c, wide));
                    }
                }
            }
        });
        test("세로 화면의 카드 너비는 화면 양쪽을 조금 남긴다", () ->
                eq(1032, Place.cardWidth(1260, 144, 12, 36, new Place.Area(1080, 2220, 72, 144))));
        test("보내지 못한 요청이 있어도 확인 카드와 중단이 먼저다", () -> {
            Outbox o = new Outbox();
            o.put("요청", false, "r", 0);
            o.begin(0);
            o.reply(409, "{\"ok\":false,\"error\":\"바쁨\"}", 0);
            eq(Screen.Kind.CONFIRM, Screen.of(st("working", "[]", false, CARD, "null"), false, o, "", "", false, "", "", false).kind);
            Screen s = Screen.of(st("working", "[]", false, "null", "null"), false, o, "", "", false, "", "", false);
            eq(Screen.Kind.UNSENT, s.kind);
            yes(s.canStop);
            no(Screen.of(st("working", "[]", false, "null", "null"), true, o, "", "", false, "", "", false).canStop);
            eq(Screen.Kind.UNSENT, Screen.of(st("working", "[]", false, CARD, "null"), true, o, "", "", false, "", "", false).kind);
        });
        test("답을 잃은 뒤의 409 는 전달되지 않았다고 말하지 않는다", () -> {
            Net.Reply gone = new Net.Reply(409, "{\"ok\":false,\"error\":\"끝난 확인\"}");
            eq("끝난 확인", AnswerNote.of(gone, false));
            eq("답이 전달됐는지 확인하지 못했습니다. 진행 상황을 확인해 주세요.", AnswerNote.of(gone, true));
            eq(null, AnswerNote.of(new Net.Reply(200, "{\"ok\":true}"), true));
            eq("답을 보내지 못했습니다. 다시 눌러 주세요.", AnswerNote.of(null, true));
        });
        test("보이지 않는 글자가 든 내용은 서명하지 않고 이모지는 받는다", () -> {
            for (int c : new int[]{0x200b, 0x200c, 0x2060, 0xfeff, 0xad, 0x3164, 0x115f, 0x1160, 0xffa0, 0x34f, 0xe0041}) {
                String bad = "보" + new String(Character.toChars(c)) + "내기";
                refused(() -> AllowText.build("s9", "i", "send", bad));
            }
            refused(() -> AllowText.build("s9", "i", "send", "보\u200d내기"));
            AllowText.build("s9", "i", "send", "가족 \ud83d\udc68\u200d\ud83d\udc69\u200d\ud83d\udc67 \u2764\ufe0f\u200d\ud83d\udd25");
        });
    }

    static void retries() {
        Net.Reply ok = new Net.Reply(200, "{\"ok\":true}");
        test("답을 못 받으면 세 번까지 보내고, 앞의 답을 잃었는지 알려 준다", () -> {
            int[] n = {0};
            Tries t = Tries.run(() -> {
                if (++n[0] < 3) throw new IOException();
                return ok;
            }, () -> true, 0);
            eq(ok, t.reply);
            yes(t.lost);
            eq(3, n[0]);
            Tries first = Tries.run(() -> ok, () -> true, 0);
            eq(ok, first.reply);
            no(first.lost);
        });
        test("새 요청이 나가면 남은 중단은 다시 보내지 않는다", () -> {
            int[] n = {0};
            boolean[] still = {true};
            Tries t = Tries.run(() -> {
                n[0]++;
                still[0] = false;
                throw new IOException();
            }, () -> still[0], 0);
            eq(null, t.reply);
            eq(1, n[0]);
        });
        test("열쇠 확인이 잠깐 실패해도 확인된 열쇠는 계속 쓴다", () -> {
            KeyGate k = new KeyGate();
            yes(k.due(0));
            k.begin(0);
            no(k.due(100_000));                     // 확인하는 중
            k.done(null, "abcd", false);
            eq(null, k.block);
            k.begin(100_000);
            k.done("연결 안 됨", "", true);
            eq(null, k.block);
            eq("abcd", k.name);
            k.begin(200_000);
            k.done("지문이 바뀜", "", false);
            eq("지문이 바뀜", k.block);
        });
        test("열쇠를 확인하지 못했으면 연결 문제는 몇 초, 다른 문제는 1분 뒤에 다시 본다", () -> {
            KeyGate k = new KeyGate();
            k.begin(0);
            k.done("연결 안 됨", "", true);
            eq("연결 안 됨", k.block);
            no(k.due(2999));
            yes(k.due(3000));
            k.begin(3000);
            k.done("지문 없음", "", false);
            no(k.due(62_999));
            yes(k.due(63_000));
        });
    }

    static void history() {
        test("지난 대화를 순서대로 읽고 날짜와 시각을 우리말로 보여 준다", () -> {
            History h = History.parse("{\"ok\":true,\"more\":true,\"items\":[{\"id\":\"a\",\"at\":0,\"mine\":true,\"text\":\"물음\"},"
                    + "{\"id\":\"b\",\"at\":43200,\"mine\":false,\"text\":\"답\"}]}");
            ZoneId seoul = ZoneId.of("Asia/Seoul");
            yes(h.more);
            eq(2, h.items.size());
            yes(h.items.get(0).mine);
            no(h.items.get(1).mine);
            eq("답", h.items.get(1).text);
            eq("1월 1일 목요일", h.items.get(0).day(seoul));
            eq("오전 9:00", h.items.get(0).time(seoul));
            eq("오후 9:00", h.items.get(1).time(seoul));
            eq("/api/phone/history", History.path(null));
            eq("/api/phone/history?before=a", History.path(h.items.get(0)));
        });
        test("비어 있으면 더 볼 것이 없고, 형식이 틀리면 거절한다", () -> {
            no(History.parse("{\"ok\":true,\"more\":true,\"items\":[]}").more);
            for (String bad : new String[]{"{}", "{\"ok\":true}", "{\"ok\":true,\"items\":[1]}",
                    "{\"ok\":true,\"items\":[{\"id\":\"a\",\"at\":0,\"text\":\"글\"}]}",
                    "{\"ok\":true,\"items\":[{\"id\":\"a\",\"mine\":true,\"text\":\"글\"}]}"})
                fails(BadReply.class, () -> History.parse(bad));
        });
    }

    /** 지어낸 대화 한 쪽. 말 하나를 "이름:날"로 적고, h 로 시작하면 일하는 동안 들린 말, a 로 시작하면 봇의 답이다. */
    static History page(boolean more, String... words) throws BadReply {
        StringBuilder b = new StringBuilder();
        for (String w : words) {
            String id = w.split(":")[0];
            long at = 86400L * Integer.parseInt(w.split(":")[1]);
            if (b.length() > 0) b.append(',');
            b.append("{\"id\":\"").append(id).append("\",\"at\":").append(at).append(",\"mine\":").append(!id.startsWith("a"))
                    .append(",\"text\":\"글 ").append(id).append("\",\"heard\":").append(id.startsWith("h")).append('}');
        }
        return History.parse("{\"ok\":true,\"more\":" + more + ",\"items\":[" + b + "]}");
    }

    static final ZoneId UTC = ZoneId.of("UTC");

    /** 화면에 나올 줄을 짧게 적는다. 날짜 줄은 #일, 접은 묶음은 +개수, 편 묶음은 -개수, 말은 그 이름이다. */
    static String rows(Chat t) {
        StringBuilder b = new StringBuilder();
        for (Chat.Row r : t.rows(UTC)) {
            if (b.length() > 0) b.append(' ');
            if (r.kind == Chat.Kind.DAY) b.append('#').append(r.day.replaceAll(".*월 |일 .*", ""));
            else if (r.kind == Chat.Kind.GROUP) b.append(r.open ? '-' : '+').append(r.items.size());
            else b.append(r.items.get(0).id);
        }
        return b.toString();
    }

    static Chat.Row group(Chat t) {
        for (Chat.Row r : t.rows(UTC)) if (r.kind == Chat.Kind.GROUP) return r;
        throw new AssertionError("묶음이 없다");
    }

    static Chat opened(boolean more, String... words) throws BadReply {
        Chat t = new Chat();
        t.fresh(page(more, words));
        return t;
    }

    static void chat() {
        test("일하는 동안 들린 말인지 읽고, 없거나 참이 아니면 거짓으로 본다", () -> {
            History h = History.parse("{\"ok\":true,\"items\":[{\"id\":\"a\",\"at\":0,\"mine\":true,\"text\":\"글\",\"heard\":true},"
                    + "{\"id\":\"b\",\"at\":0,\"mine\":true,\"text\":\"글\",\"heard\":null},{\"id\":\"c\",\"at\":0,\"mine\":true,\"text\":\"글\"}]}");
            yes(h.items.get(0).heard);
            no(h.items.get(1).heard);
            no(h.items.get(2).heard);
        });
        test("날이 바뀔 때마다 날짜 줄을 넣는다", () -> {
            eq("", rows(new Chat()));
            eq("#1 q1 a1 #2 q2", rows(opened(false, "q1:0", "a1:0", "q2:1")));
        });
        test("들린 말이 세 개 이상 이어지면 접고, 두 개까지는 그대로 둔다", () -> {
            eq("#1 q1 +3 a1", rows(opened(false, "q1:0", "h1:0", "h2:0", "h3:0", "a1:0")));
            eq("#1 q1 h1 h2 a1 h3", rows(opened(false, "q1:0", "h1:0", "h2:0", "a1:0", "h3:0")));
            eq("#1 +3 q1 +4", rows(opened(false, "h1:0", "h2:0", "h3:0", "q1:0", "h4:0", "h5:0", "h6:0", "h7:0")));
        });
        test("날이 바뀌면 이어진 말도 따로 센다", () -> {
            eq("#1 h1 h2 #2 h3 h4", rows(opened(false, "h1:0", "h2:0", "h3:1", "h4:1")));
            eq("#1 +3 #2 h4", rows(opened(false, "h1:0", "h2:0", "h3:0", "h4:1")));
        });
        test("묶음을 누르면 펴지고 다시 누르면 접힌다. 다른 묶음은 그대로다", () -> {
            Chat t = opened(false, "h1:0", "h2:0", "h3:0", "q1:0", "h4:0", "h5:0", "h6:0");
            t.toggle(group(t));
            eq("#1 -3 h1 h2 h3 q1 +3", rows(t));
            t.toggle(group(t));
            eq("#1 +3 q1 +3", rows(t));
        });
        test("앞의 대화를 붙이면 날짜 줄이 겹치지 않고, 더 있는지는 앞쪽을 따른다", () -> {
            Chat t = opened(true, "q2:1", "a2:1");
            t.older(page(false, "q1:0", "a1:1"));
            eq("#1 q1 #2 a1 q2 a2", rows(t));
            no(t.more());
            eq("q1", t.first().id);
        });
        test("앞의 대화와 이어진 묶음은 하나로 합치고, 펴 두었으면 편 채로 둔다", () -> {
            Chat t = opened(true, "h3:0", "h4:0", "a1:0");
            t.older(page(false, "q1:0", "h1:0", "h2:0"));
            eq("#1 q1 +4 a1", rows(t));
            t = opened(true, "h3:0", "h4:0", "h5:0", "a1:0");
            t.toggle(group(t));
            t.older(page(false, "h1:0", "h2:0"));
            eq("#1 -5 h1 h2 h3 h4 h5 a1", rows(t));
            t.toggle(group(t));
            eq("#1 +5 a1", rows(t));
        });
        test("최근 대화를 다시 읽으면 불러온 앞의 대화를 지키고 겹치는 자리부터 새것으로 바꾼다", () -> {
            Chat t = opened(true, "q2:0", "a2:0", "q3:0");
            t.older(page(true, "q1:0", "a1:0"));
            yes(t.latest(page(false, "a2:0", "q4:0", "a4:0")));        // q3 은 봇이 "-"로 답해 빠졌다
            eq("#1 q1 a1 q2 a2 q4 a4", rows(t));
            yes(t.more());
        });
        test("맨 앞부터 다시 읽었으면 더 있는지도 새것을 따른다", () -> {
            Chat t = opened(false, "q1:0", "a1:0");
            yes(t.latest(page(true, "q1:0", "a1:0")));
            yes(t.more());
        });
        test("다시 읽은 쪽과 이어지지 않으면 새 쪽만 남긴다", () -> {
            Chat t = opened(false, "q1:0", "a1:0");
            yes(t.latest(page(true, "q8:1", "a8:1")));
            eq("#2 q8 a8", rows(t));
            yes(t.more());
        });
        test("달라진 것이 없으면 그렇다고 알린다", () -> {
            Chat t = opened(true, "q2:0", "a2:0");
            t.older(page(false, "q1:0", "a1:0"));
            no(t.latest(page(true, "q2:0", "a2:0")));
            no(t.latest(page(true, "a2:0")));
            eq("#1 q1 a1 q2 a2", rows(t));
            no(new Chat().latest(page(false)));
        });
        test("다시 읽어 묶음이 길어져도 펴 둔 것을 지킨다", () -> {
            Chat t = opened(false, "q1:0", "h1:0", "h2:0", "h3:0");
            t.toggle(group(t));
            yes(t.latest(page(false, "q1:0", "h1:0", "h2:0", "h3:0", "h4:0", "a1:0")));
            eq("#1 q1 -4 h1 h2 h3 h4 a1", rows(t));
        });
        test("새로 열면 앞서 불러온 것과 펴 둔 묶음을 잊는다", () -> {
            Chat t = opened(false, "h1:0", "h2:0", "h3:0");
            t.toggle(group(t));
            t.fresh(page(true, "h1:0", "h2:0", "h3:0"));
            eq("#1 +3", rows(t));
            yes(t.more());
        });
        test("바뀐 줄만 다시 그리도록 앞뒤로 같은 줄을 센다", () -> {
            Chat t = opened(false, "q1:0", "h1:0", "h2:0", "h3:0", "a1:0");
            List<Chat.Row> old = t.rows(UTC);
            t.toggle(group(t));
            List<Chat.Row> now = t.rows(UTC);
            eq(2, Chat.head(old, now));
            eq(1, Chat.tail(old, now));
            eq(0, Chat.head(old, List.of()));
            eq(now.size(), Chat.head(now, t.rows(UTC)));
            eq(0, Chat.tail(now, t.rows(UTC)));                          // 앞에서 센 줄을 뒤에서 또 세지 않는다
        });
        test("보던 말이 묶음으로 접혀도 그 자리를 찾는다", () -> {
            Chat t = opened(true, "h3:0", "h4:0", "a1:0");
            t.older(page(false, "q1:0", "h1:0", "h2:0"));
            eq(2, Chat.find(t.rows(UTC), "h4"));
            eq(3, Chat.find(t.rows(UTC), "a1"));
            eq(-1, Chat.find(t.rows(UTC), "없음"));
            t.toggle(group(t));
            eq(6, Chat.find(t.rows(UTC), "h4"));                         // 펴 두었으면 묶음 줄이 아니라 그 말이다
        });
    }

    static void watch() {
        test("일하는지나 결과가 바뀔 때만 최근 대화를 다시 읽는다", () -> {
            PhoneState idle = st("ready", "[]", false, "null", "null"), busy = st("working", "[]", false, "null", "null");
            PhoneState step = st("working", "[{\"text\":\"여는 중\",\"at\":1}]", true, CARD, "null");
            PhoneState done = st("ready", "[]", false, "null", "{\"id\":\"r1\",\"text\":\"끝\"}");
            Watch w = new Watch();
            w.begin(idle);
            no(w.due(idle, 0));
            yes(w.due(busy, 0));
            w.begin(busy);
            no(w.due(step, 1000));
            yes(w.due(done, 1000));
            w.begin(done);
            no(w.due(done, 2000));
        });
        test("말풍선이 꺼졌거나 상태를 모르면 읽지 않고, 다시 알게 됐을 때 달라졌는지 본다", () -> {
            PhoneState idle = st("ready", "[]", false, "null", "null");
            Watch w = new Watch();
            w.begin(idle);
            no(w.due(null, 0));
            no(w.due(idle, 0));
            w.begin(null);
            no(w.due(null, 0));
            yes(w.due(idle, 0));
        });
        test("최근 대화를 읽지 못하면 15초 뒤에 다시 읽는다", () -> {
            PhoneState idle = st("ready", "[]", false, "null", "null"), busy = st("working", "[]", false, "null", "null");
            Watch w = new Watch();
            w.begin(idle);
            w.begin(busy);
            w.failed(1000);
            no(w.due(busy, 15_999));
            yes(w.due(busy, 16_000));
            w.begin(busy);
            no(w.due(busy, 99_000));
        });
    }

    static void refused(Runnable r) {
        try {
            r.run();
        } catch (IllegalArgumentException e) {
            return;
        }
        throw new AssertionError("거절해야 한다");
    }

    static void wire(int port) throws Exception {
        Net net = new Net("http://127.0.0.1:" + port);
        KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
        g.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = g.generateKeyPair();
        String pub = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());

        test("요청의 답을 잃어도 같은 rid로 다시 보내면 한 번만 전달된다", () -> {
            net.post("/fake/set", Json.object("drop_replies", 1));
            Outbox o = new Outbox();
            o.put("계산기 열어 줘", true, "rid-1", 0);
            long now = 0;
            int lost = 0;
            while (!o.empty() && now < 60_000) {
                if (o.begin(now)) {
                    try {
                        Net.Reply r = net.post("/api/phone/request", o.json());
                        o.reply(r.code, r.body, now);
                    } catch (java.io.IOException e) {
                        lost++;
                        o.lost(now);
                    }
                }
                now += 500;
            }
            eq(1, lost);
            yes(o.empty());
            eq("{\"requests\": [\"계산기 열어 줘\"], \"voices\": [true]", net.get("/fake/log").body.split(", \"answers\"")[0]);
        });
        test("앱이 만든 글의 서명을 openssl이 받아들이고, 다른 내용의 서명은 막는다", () -> {
            Net.Reply k = net.post("/api/phone/key", Json.object("device", "s9", "pub", pub));
            eq(200, k.code);
            eq(AllowText.keyName(pair.getPublic().getEncoded()), k.field("name"));
            net.post("/fake/confirm", Json.object("device", "s9", "risk", "send", "what", "\"보내기\" 누르기"));
            PhoneState.Confirm c = PhoneState.parse(net.get("/api/phone/state").body).confirm;
            yes(c.finger);
            eq(403, answer(net, pair, c, "계산기 열기").code);
            eq("지문 서명이 맞지 않습니다.", answer(net, pair, c, "계산기 열기").error());
            eq(200, answer(net, pair, c, c.what).code);
            eq(409, answer(net, pair, c, c.what).code);
        });
        test("지난 대화를 처음까지 이어서 읽는다", () -> {
            History h = History.parse(net.get(History.path(null)).body);
            Chat t = new Chat();
            t.fresh(h);
            while (t.more()) t.older(History.parse(net.get(History.path(t.first())).body));
            eq("t0", t.first().id);
            List<Integer> groups = new ArrayList<>();
            int said = 0;
            for (Chat.Row r : t.rows(ZoneId.of("Asia/Seoul"))) {
                if (r.kind == Chat.Kind.GROUP) groups.add(r.items.size());
                if (r.kind == Chat.Kind.SAID) said++;
            }
            eq(List.of(4, 5), groups);                                   // 넷은 쪽 경계에 걸쳐 있던 묶음이다
            eq(50 + 2 + 1, said);                                        // 앞 시험에서 보낸 요청 하나가 더 있다
        });
        test("서버가 없으면 연결 오류가 난다", () ->
                fails(java.io.IOException.class, () -> new Net("http://127.0.0.1:1").get("/api/phone/state")));
    }

    static Net.Reply answer(Net net, KeyPair pair, PhoneState.Confirm c, String what) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(pair.getPrivate());
        s.update(AllowText.build(c.device, c.id, c.risk, what).getBytes(StandardCharsets.UTF_8));
        return net.post("/api/phone/answer", Json.object("id", c.id, "allow", true, "sig", Base64.getEncoder().encodeToString(s.sign())));
    }
}

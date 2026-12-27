import kr.hc.phoneadb.core.BadReply;
import kr.hc.phoneadb.core.Buzz;
import kr.hc.phoneadb.core.Notice;
import kr.hc.phoneadb.core.Notice.Kind;
import kr.hc.phoneadb.core.Notice.Wait;
import kr.hc.phoneadb.core.Pace;
import kr.hc.phoneadb.core.PhoneState;
import kr.hc.phoneadb.core.Place;
import kr.hc.phoneadb.core.Strip;

/** "끌어서 끄기"와 "알림" 판단의 시험 */
final class NoticeTest extends CoreTest {
    static void run() {
        strip();
        done();
        stuck();
        confirm();
        clearing();
        waiting();
        pace();
        buzz();
    }

    static PhoneState at(String bot, boolean stop, String confirm, String result) throws BadReply {
        return st(bot, "[]", stop, confirm == null ? "null" : CARD.replace("\"c1\"", "\"" + confirm + "\""),
                result == null ? "null" : "{\"id\":\"" + result + "\",\"text\":\"답\"}");
    }

    static PhoneState work() throws BadReply { return at("working", false, null, null); }

    static PhoneState idle() throws BadReply { return at("ready", false, null, null); }

    static PhoneState answer(String id) throws BadReply { return at("ready", false, null, id); }

    /** 서비스가 떠서 쉬는 상태를 한 번 읽은 뒤 */
    static Notice fresh() throws BadReply {
        Notice n = new Notice(Kind.NONE);
        see(n, idle(), 0);
        return n;
    }

    static Kind see(Notice n, PhoneState s, int second) { return n.see(s, second * 1000L, false); }

    /** 0초에 요청을 전달하고 1초에 일하는 것을 보았다. */
    static Notice asked() throws BadReply {
        Notice n = fresh();
        n.sent(0);
        eq(Kind.NONE, see(n, work(), 1));
        return n;
    }

    static void strip() {
        Place.Area a = new Place.Area(1080, 2220, 72, 144);
        int top = 2220 - 144 - 216;
        test("띠는 화면 맨 아래에 가로로 길게, 내비게이션 막대 자리까지 덮는다", () ->
                eq(new Place.Box(0, top, 1080, 216 + 144), new Strip(a, 216, 500).box));
        test("띠에 들어가고 나갈 때 한 번씩만 바뀐다", () -> {
            Strip s = new Strip(a, 216, 500);
            no(s.in());
            no(s.move(top - 1));
            no(s.in());
            yes(s.move(top));
            yes(s.in());
            no(s.move(2219));
            yes(s.in());
            yes(s.move(top - 1));
            no(s.in());
            yes(s.move(top + 50));
            yes(s.in());
        });
        test("띠 안에서 시작하면 한 번 나갔다가 다시 들어와야 띠에 든 것이다", () -> {
            Strip s = new Strip(a, 216, top);
            no(s.move(top + 10));
            no(s.in());
            no(s.move(top - 1));
            no(s.in());
            yes(s.move(top));
            yes(s.in());
        });
        test("띠 밖에서 시작했으면 첫 움직임에 바로 띠로 들어와도 띠에 든 것이다", () -> {
            Strip s = new Strip(a, 216, 500);
            yes(s.move(top));
            yes(s.in());
        });
    }

    static void done() {
        test("시킨 일이 끝나면 한 번만 알린다", () -> {
            Notice n = asked();
            eq(Kind.DONE, see(n, answer("r1"), 5));
            eq(Kind.DONE, n.up());
            for (int t = 6; t < 100; t++) eq(Kind.NONE, see(n, answer("r1"), t));
            eq(Kind.DONE, n.up());
        });
        test("일하는 중에 먼저 온 답은 일이 끝난 뒤에 알린다", () -> {
            Notice n = asked();
            eq(Kind.NONE, see(n, at("working", false, null, "r1"), 5));
            eq(Kind.DONE, see(n, answer("r1"), 6));
        });
        test("첫 상태를 읽기 전에 보낸 요청의 답도 알린다", () -> {
            Notice n = new Notice(Kind.NONE);
            n.sent(0);
            eq(Kind.DONE, see(n, answer("r1"), 2));
        });
        test("전달됐다는 응답을 잃어 다시 보내는 사이에 끝난 일도, 전달을 확인한 뒤에 알린다", () -> {
            Notice n = fresh();
            eq(Kind.NONE, n.see(answer("r1"), 1000, true));
            n.sent(2000);
            eq(Kind.DONE, see(n, answer("r1"), 3));
            eq(Kind.NONE, see(n, answer("r1"), 4));
        });
        test("앞 요청을 아직 기다리는 동안 다시 보내던 요청이 끝나도, 전달을 확인한 뒤에 한 번 알리고 남겨 둔다", () -> {
            Notice n = asked();
            eq(Kind.DONE, see(n, answer("r1"), 5));
            eq(Kind.NONE, n.see(answer("r2"), 8000, true));
            n.sent(9000);
            eq(Kind.DONE, see(n, answer("r2"), 10));
            eq(Kind.DONE, n.up());
            eq(Kind.NONE, see(n, answer("r2"), 11));
        });
        test("앱이 뜰 때 이미 있던 답은 요청을 보내는 중이었어도 알리지 않는다", () -> {
            Notice n = new Notice(Kind.NONE);
            eq(Kind.NONE, n.see(answer("r1"), 0, true));
            n.sent(1000);
            eq(Kind.NONE, see(n, answer("r1"), 2));
        });
        test("말풍선으로 시키지 않은 일의 답은 알리지 않는다", () -> {
            Notice n = fresh();
            eq(Kind.NONE, see(n, work(), 1));
            eq(Wait.NO, n.waits(1000));
            eq(Kind.NONE, see(n, answer("r1"), 5));
        });
        test("처음 떴을 때 이미 있던 답은 알리지 않는다", () -> {
            Notice n = new Notice(Kind.NONE);
            eq(Kind.NONE, see(n, answer("r1"), 0));
            eq(Kind.NONE, see(n, answer("r1"), 1));
            eq(Wait.NO, n.waits(1000));
        });
        test("처음 떴을 때 봇이 일하고 있으면 끝났을 때 알린다", () -> {
            Notice n = new Notice(Kind.NONE);
            eq(Kind.NONE, see(n, at("working", false, null, "r1"), 0));
            eq(Wait.YES, n.waits(0));
            eq(Kind.DONE, see(n, answer("r1"), 5));
        });
        test("일하는 중에 보낸 다음 요청의 답도 따로 알린다", () -> {
            Notice n = asked();
            n.sent(3000);
            eq(Kind.DONE, see(n, answer("r1"), 5));
            eq(Kind.NONE, see(n, work(), 34));
            eq(Kind.NONE, see(n, work(), 90));
            eq(Kind.DONE, see(n, answer("r2"), 95));
        });
        test("알린 뒤 30초가 조용하면 멈췄다고 하지 않고 기다리기를 끝낸다", () -> {
            Notice n = asked();
            eq(Kind.DONE, see(n, answer("r1"), 5));
            eq(Kind.NONE, see(n, idle(), 34));
            eq(Wait.YES, n.waits(34_000));
            eq(Kind.NONE, see(n, idle(), 35));
            eq(Wait.NO, n.waits(35_000));
            eq(Kind.NONE, see(n, work(), 40));
            eq(Kind.NONE, see(n, answer("r2"), 45));
        });
        test("알린 뒤 봇이 잠깐 더 일했더라도 답이 그대로 있으면 멈춘 것이 아니다", () -> {
            Notice n = asked();
            eq(Kind.DONE, see(n, answer("r1"), 5));
            see(n, at("working", false, null, "r1"), 6);
            for (int t = 7; t < 60; t++) eq(Kind.NONE, see(n, answer("r1"), t));
            eq(Wait.NO, n.waits(60_000));
        });
        test("중단하면 알리지 않고 기다리기를 끝낸다", () -> {
            Notice n = asked();
            eq(Kind.NONE, see(n, at("working", true, null, null), 5));
            eq(Wait.NO, n.waits(5000));
            eq(Kind.NONE, see(n, at("ready", true, null, "r1"), 6));
            eq(Kind.NONE, see(n, work(), 7));
            for (int t = 8; t < 60; t++) eq(Kind.NONE, see(n, answer("r1"), t));
        });
        test("중단한 일의 답은 다음 요청을 보내는 사이에 와도 알리지 않는다", () -> {
            Notice n = asked();
            eq(Kind.NONE, n.see(at("ready", true, null, "r1"), 5000, true));
            n.sent(6000);
            eq(Kind.NONE, see(n, answer("r1"), 7));
        });
    }

    static void stuck() {
        test("30초 동안 일도 답도 확인도 없으면 멈췄다고 한 번 알린다", () -> {
            Notice n = asked();
            for (int t = 10; t < 40; t++) eq(Kind.NONE, see(n, idle(), t));
            eq(Kind.STUCK, see(n, idle(), 40));
            eq(Kind.STUCK, n.up());
            eq(Wait.NO, n.waits(40_000));
            for (int t = 41; t < 120; t++) eq(Kind.NONE, see(n, idle(), t));
        });
        test("봇 창이 답을 기다리거나 꺼져 있어도 멈춘 것이다", () -> {
            for (String bot : new String[]{"blocked", "off"}) {
                Notice n = asked();
                see(n, at(bot, false, null, null), 10);
                eq(Kind.STUCK, see(n, at(bot, false, null, null), 40));
            }
        });
        test("다시 일하거나 새로 시키면 30초를 처음부터 센다", () -> {
            Notice n = asked();
            see(n, idle(), 10);
            see(n, work(), 35);
            eq(Kind.NONE, see(n, idle(), 41));
            n.sent(60_000);
            eq(Kind.NONE, see(n, idle(), 72));
            eq(Kind.STUCK, see(n, idle(), 102));
        });
        test("연결이 끊겨 보지 못한 시간은 쉰 시간으로 세지 않는다", () -> {
            Notice n = asked();
            eq(Kind.NONE, see(n, idle(), 200));
            eq(Kind.STUCK, see(n, idle(), 230));
        });
        test("멈췄다고 알린 뒤에도 답이 오거나 다시 일하면 끝났다고 알린다", () -> {
            for (boolean again : new boolean[]{false, true}) {
                Notice n = asked();
                see(n, idle(), 10);
                eq(Kind.STUCK, see(n, idle(), 40));
                if (again) {
                    eq(Kind.NONE, see(n, work(), 50));
                    eq(Wait.YES, n.waits(50_000));
                }
                eq(Kind.DONE, see(n, answer("r1"), 60));
                eq(Kind.DONE, n.up());
            }
        });
        test("멈췄다고 알린 뒤 중단하면 그 뒤의 답은 알리지 않는다", () -> {
            Notice n = asked();
            see(n, idle(), 10);
            eq(Kind.STUCK, see(n, idle(), 40));
            see(n, at("ready", true, null, null), 45);
            eq(Kind.NONE, see(n, answer("r1"), 60));
        });
        test("알린 뒤 봇이 다음 일을 하다가 답 없이 멈추면 멈췄다고 알린다", () -> {
            Notice n = asked();
            eq(Kind.DONE, see(n, answer("r1"), 5));
            eq(Kind.NONE, see(n, work(), 10));
            eq(Kind.NONE, see(n, idle(), 20));
            eq(Kind.STUCK, see(n, idle(), 50));
        });
        test("멈췄다고 알린 뒤에 온 답을 알리고 나서도 30초 동안은 다음 일을 본다", () -> {
            Notice n = asked();
            see(n, idle(), 10);
            eq(Kind.STUCK, see(n, idle(), 40));
            eq(Kind.DONE, see(n, answer("r1"), 60));
            eq(Kind.NONE, see(n, work(), 70));
            eq(Kind.DONE, see(n, answer("r2"), 80));
        });
        test("멈췄다고 알린 뒤에 온 답을 알리고 30초가 조용하면 기다리기를 끝낸다", () -> {
            Notice n = asked();
            see(n, idle(), 10);
            eq(Kind.STUCK, see(n, idle(), 40));
            eq(Kind.DONE, see(n, answer("r1"), 60));
            eq(Kind.NONE, see(n, answer("r1"), 90));
            eq(Wait.NO, n.waits(90_000));
        });
    }

    static void confirm() {
        test("새 확인마다 시킨 곳과 관계없이 한 번 알리고, 사라지면 지운다", () -> {
            Notice n = fresh();
            eq(Kind.CONFIRM, see(n, at("working", false, "c1", null), 1));
            eq(Kind.NONE, see(n, at("working", false, "c1", null), 2));
            eq(Kind.CONFIRM, n.up());
            eq(Kind.CONFIRM, see(n, at("working", false, "c2", null), 3));
            eq(Kind.NONE, see(n, work(), 4));
            eq(Kind.NONE, n.up());
        });
        test("확인이 떠 있는 동안은 멈춘 것도 끝난 것도 아니다", () -> {
            Notice n = asked();
            eq(Kind.CONFIRM, see(n, at("ready", false, "c1", null), 10));
            for (int t = 11; t < 100; t++) eq(Kind.NONE, see(n, at("ready", false, "c1", "r1"), t));
            eq(Kind.CONFIRM, n.up());
            eq(Kind.DONE, see(n, answer("r1"), 100));
            eq(Kind.DONE, n.up());
        });
        test("다시 뜬 앱은 남아 있던 확인 알림도 확인이 없으면 지운다", () -> {
            Notice n = new Notice(Kind.CONFIRM);
            eq(Kind.CONFIRM, n.up());
            see(n, idle(), 0);
            eq(Kind.NONE, n.up());
        });
    }

    static void clearing() {
        test("카드를 만지면 끝남과 멈춤 알림을 지우고, 다시 띄우지 않는다", () -> {
            Notice n = asked();
            see(n, answer("r1"), 5);
            n.clear();
            eq(Kind.NONE, n.up());
            eq(Kind.NONE, see(n, answer("r1"), 6));
            n = asked();
            see(n, idle(), 10);
            see(n, idle(), 40);
            n.clear();
            eq(Kind.NONE, n.up());
        });
        test("확인 알림은 만지는 것으로 지우지 않는다", () -> {
            Notice n = fresh();
            see(n, at("working", false, "c1", null), 1);
            n.clear();
            eq(Kind.CONFIRM, n.up());
        });
        test("새 요청을 전달하면 끝남 알림을 지우고, 확인 알림은 확인이 사라질 때 지운다", () -> {
            Notice n = asked();
            see(n, answer("r1"), 5);
            n.sent(6000);
            eq(Kind.NONE, n.up());
            n = fresh();
            see(n, at("working", false, "c1", null), 1);
            n.sent(2000);
            eq(Kind.CONFIRM, n.up());
            eq(Kind.NONE, see(n, at("working", false, "c1", null), 3));
            eq(Kind.CONFIRM, n.up());
            see(n, work(), 4);
            eq(Kind.NONE, n.up());
        });
    }

    static void waiting() {
        test("마지막 요청 뒤 1시간이 지나면 늦은 것이고, 새로 시키면 다시 센다", () -> {
            Notice n = asked();
            eq(Wait.YES, n.waits(3_599_999));
            eq(Wait.LATE, n.waits(3_600_000));
            eq(Kind.DONE, see(n, answer("r1"), 4000));
            n.sent(5_000_000);
            eq(Wait.YES, n.waits(5_000_000));
        });
    }

    static void pace() {
        test("기다리는 중이면 화면이 꺼져 있어도 3초마다, 끊겼으면 15초마다 읽는다", () -> {
            eq(3000L, Pace.next(true, Wait.YES, false, 0));
            eq(3000L, Pace.next(false, Wait.YES, false, 0));
            eq(3000L, Pace.next(true, Wait.YES, false, 1));
            eq(15000L, Pace.next(true, Wait.YES, false, 2));
        });
        test("1시간이 지나면 화면이 꺼진 동안에는 읽지 않는다", () -> {
            eq(-1L, Pace.next(true, Wait.LATE, false, 0));
            eq(-1L, Pace.next(true, Wait.LATE, false, 2));
            eq(1000L, Pace.next(true, Wait.LATE, true, 0));
        });
        test("화면이 켜져 있으면 일하는 동안 1초, 기다리기만 하면 3초마다 읽는다", () -> {
            eq(1000L, Pace.next(true, Wait.YES, true, 0));
            eq(3000L, Pace.next(false, Wait.YES, true, 0));
            eq(2000L, Pace.next(true, Wait.YES, true, 1));
            eq(5000L, Pace.next(true, Wait.YES, true, 2));
        });
    }

    static void buzz() {
        test("진동은 짧게 두 번이고, 조금 늦게 울려도 진동하는 동안으로 본다", () -> {
            long[] p = Buzz.pattern();
            eq(4, p.length);
            eq(0L, p[0]);
            long all = p[1] + p[2] + p[3];
            yes(all <= 500);
            Buzz b = new Buzz();
            no(b.on(1000));
            b.start(1000);
            yes(b.on(1000));
            yes(b.on(1000 + all + 400));
            no(b.on(3000));
        });
        test("진동하는 동안과 그 뒤 0.5초의 소리로는 말이 시작되지 않는다", () -> {
            Buzz b = new Buzz();
            b.start(0);
            HearTest.Room r = new HearTest.Room().play("________");
            int beats = 0;
            for (; b.on(beats * 100L); beats++) r.put('!', HearTest.VOICE, true);
            yes(beats > 0);
            r.play("가나다라마");
            eq(0, r.says.size());
            r.play("바사");
            eq(1, r.says.size());
        });
    }
}

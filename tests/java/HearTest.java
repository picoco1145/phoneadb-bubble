import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import kr.hc.phoneadb.core.Asked;
import kr.hc.phoneadb.core.Ear;
import kr.hc.phoneadb.core.Fold;
import kr.hc.phoneadb.core.MicWord;
import kr.hc.phoneadb.core.Mute;
import kr.hc.phoneadb.core.Outbox;
import kr.hc.phoneadb.core.PhoneSound;
import kr.hc.phoneadb.core.PhoneState;
import kr.hc.phoneadb.core.Rest;
import kr.hc.phoneadb.core.Route;
import kr.hc.phoneadb.core.Say;
import kr.hc.phoneadb.core.Screen;
import kr.hc.phoneadb.core.StopWord;
import kr.hc.phoneadb.core.Talk;
import kr.hc.phoneadb.core.Trail;

/** "계속 듣기" 판단의 시험. 소리 토막 하나가 0.1초이고, 토막마다 글자 하나를 싣는다. */
final class HearTest extends CoreTest {
    static final int QUIET = 10, SOFT = 25, VOICE = 1000;

    static void run() {
        ear();
        noise();
        phoneSound();
        joining();
        route();
        stopWords();
        micWords();
        rest();
        fold();
        shown();
        rest2();
    }

    /** 소리를 흘려 넣고, 말마다 실린 글자를 모은다. '_' 조용함, 작은 영문자는 기준보다 작은 소리, 나머지는 목소리 */
    static final class Room {
        final Ear ear = new Ear();
        final List<Say> says = new ArrayList<>();
        int quiet = QUIET;

        Room play(String sound) {
            for (char c : sound.toCharArray()) put(c, c == '_' ? quiet : c >= 'a' && c <= 'z' ? SOFT : VOICE, false);
            return this;
        }

        Ear.Did put(char c, int rms, boolean loud) {
            Ear.Did d = ear.beat(new byte[]{(byte) (c >> 8), (byte) c}, rms, loud);
            if (d == Ear.Did.START) says.add(ear.say());
            return d;
        }

        Room loud(int beats) {
            for (int i = 0; i < beats; i++) put('!', VOICE, true);
            return this;
        }

        String text(int i) {
            StringBuilder b = new StringBuilder();
            for (byte[] p : says.get(i).pcm()) b.append((char) (p[0] << 8 | p[1] & 0xff));
            return b.toString();
        }

        String heard() {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < says.size(); i++) b.append(i == 0 ? "" : "|").append(text(i).replace("_", ""));
            return b.toString();
        }
    }

    static String letters(int n) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < n; i++) b.append((char) ('가' + i));
        return b.toString();
    }

    static void ear() {
        test("토막의 크기를 잰다. 모두 0일 때만 0이다", () -> {
            eq(0, Ear.rms(new byte[3200], 3200));
            byte[] one = new byte[3200];
            one[0] = 1;
            eq(1, Ear.rms(one, 3200));
            byte[] b = new byte[3200];
            for (int i = 0; i < b.length; i += 2) {
                int v = i % 4 == 0 ? 300 : -300;
                b[i] = (byte) v;
                b[i + 1] = (byte) (v >> 8);
            }
            eq(300, Ear.rms(b, 3200));
        });
        test("조용하면 말이 시작되지 않고, 한 토막만 튀어도 시작되지 않는다", () -> {
            Room r = new Room().play("____________가____________나_____");
            eq(0, r.says.size());
        });
        test("세 토막 가운데 두 토막이면 시작하고, 앞 0.8초를 함께 넣는다", () -> {
            Room r = new Room().play("______________가_나");
            eq(1, r.says.size());
            eq("_____가_나", r.text(0));
        });
        test("작게 시작한 첫 음절도 잘리지 않는다", () -> {
            Room r = new Room().play("__________ab가나다_________");
            eq("ab가나다", r.heard());
        });
        test("0.9초 조용하면 끝나고, 0.8초까지는 이어진다", () -> {
            Room r = new Room().play("________가나다________라마");
            eq(1, r.says.size());
            no(r.says.get(0).ended());
            r.play("________");
            no(r.says.get(0).ended());
            r.play("_");
            yes(r.says.get(0).ended());
            eq("가나다라마", r.heard());
        });
        test("끝난 뒤 바로 이어 말해도 빠지거나 겹치지 않는다", () -> {
            Room r = new Room().play("________가나다_________라마바__________사아자_________");
            eq("가나다|라마바|사아자", r.heard());
        });
        test("9초가 지나면 0.3초만 조용해도 닫는다", () -> {
            Room r = new Room().play("________" + letters(70) + "___" + letters(20));
            no(r.says.get(0).ended());
            r.play("__");
            no(r.says.get(0).ended());
            r.play("_");
            yes(r.says.get(0).ended());
        });
        test("11초에는 무조건 닫고, 이어지는 말은 빠지거나 겹치지 않는다", () -> {
            String all = letters(250);
            Room r = new Room().play("________" + all + "_________");
            eq(3, r.says.size());
            eq(110, r.says.get(0).pcm().size());
            eq(110, r.says.get(1).pcm().size());
            eq(all, r.heard().replace("|", ""));
        });
        test("작은 목소리도 알아듣는다", () -> {
            Room r = new Room();
            for (int i = 0; i < 20; i++) r.put('_', 12, false);
            for (int i = 0; i < 3; i++) r.put('가', 65, false);
            eq(1, r.says.size());
        });
        test("듣던 말을 버리면 남은 말은 받지 않고, 조용해진 뒤의 말은 새로 받는다", () -> {
            Room r = new Room().play("________가나");
            r.ear.cut();
            no(r.ear.speaking());
            r.play("다라_________마바_________");
            eq(2, r.says.size());
            eq("마바", r.text(1).replace("_", ""));
            no(r.says.get(0).ended());
        });
        test("말이 멎은 뒤에 버리면 바로 이어 한 말을 받는다", () -> {
            Room r = new Room().play("________가나___");
            r.ear.cut();
            r.play("다라_________");
            eq("다라", r.text(1).replace("_", ""));
        });
        test("버린 말은 끝났다고 알리지 않는다", () -> {
            Room r = new Room().play("________가나");
            r.ear.cut();
            for (char c : "다라_________".toCharArray()) eq(Ear.Did.NOTHING, r.put(c, c == '_' ? QUIET : VOICE, false));
        });
        test("듣던 말을 바로 끝맺으면 거기까지가 한 말이 되고, 이어지던 나머지는 받지 않는다", () -> {
            Room r = new Room().play("________가나");
            r.ear.end();
            yes(r.says.get(0).ended());
            no(r.ear.speaking());
            no(r.ear.voice());
            r.play("다라_________마바_________");
            eq("가나|마바", r.heard());
        });
        test("말이 멎은 뒤에 끝맺으면 바로 이어 한 말을 새로 받는다", () -> {
            Room r = new Room().play("________가나___");
            r.ear.end();
            r.play("다라_________");
            eq("가나|다라", r.heard());
        });
        test("듣는 말이 없거나 버린 말이면 끝맺을 것이 없다", () -> {
            Room r = new Room().play("________");
            r.ear.end();
            r.play("가나");
            r.ear.cut();
            r.ear.end();
            no(r.says.get(0).ended());
            r.play("다_________라마");
            eq("라마", r.text(1).replace("_", ""));
        });
        test("말로 받지 않은 큰 소리와 버린 말의 나머지는 말소리로 치지 않는다", () -> {
            Room r = new Room().play("________가");
            no(r.ear.voice());
            r.play("나");
            yes(r.ear.voice());
            r.ear.cut();
            r.play("다");
            no(r.ear.voice());
        });
        test("녹음기를 닫았다 열면 앞소리를 이어 붙이지 않는다", () -> {
            Room r = new Room().play("____가");
            r.ear.reset();
            r.play("나다");
            eq("나다", r.text(0));
        });
        test("녹음기를 닫았다 열면 폰 소리 뒤에 막던 시간도 남지 않는다", () -> {
            Room r = new Room().play("________").loud(3);
            r.ear.reset();
            r.play("가나");
            eq("가나", r.heard());
        });
        test("소리가 2초 넘게 모두 0이거나 시스템이 소리를 끊으면 한 번만 알린다", () -> {
            Mute m = new Mute();
            for (int i = 0; i < 20; i++) no(m.beat(0, false));
            yes(m.beat(0, false));
            no(m.beat(0, false));
            no(m.beat(5, false));
            yes(m.beat(5, true));
            no(m.beat(5, true));
        });
    }

    static void noise() {
        test("기준은 주변 소음의 2.5배이고 30보다 낮아지지 않는다", () -> {
            Room r = new Room();
            for (int i = 0; i < 100; i++) r.put('_', 4, false);
            eq(30, r.ear.line());
            for (int i = 0; i < 300; i++) r.put('_', 24, false);
            yes(Math.abs(r.ear.line() - 60) <= 2);
        });
        test("글이 없이 끝난 말은 소음으로 보아 기준을 올리고, 소음이 사라지면 2초 안에 내려온다", () -> {
            Room r = new Room().play("________");
            for (int i = 0; i < 110; i++) r.put('_', 400, false);
            yes(r.says.get(0).ended());
            r.ear.unheard(r.says.get(0));
            eq(1000, r.ear.line());
            r.play("____________________");
            eq(30, r.ear.line());
        });
        test("짧은 소음 하나로는 기준이 오르지 않는다", () -> {
            Room r = new Room().play("________가나_________");
            r.ear.unheard(r.says.get(0));
            eq(30, r.ear.line());
        });
        test("말하는 동안에는 기준이 바뀌지 않는다", () -> {
            Room r = new Room().play("________가나다라마바사");
            eq(30, r.ear.line());
        });
    }

    static void phoneSound() {
        test("폰 소리가 나는 토막과 그 뒤 0.5초에는 말이 시작되지 않는다", () -> {
            Room r = new Room().play("________").loud(3).play("가나다라마");
            eq(0, r.says.size());
            r.play("바사");
            eq("가나다라마바사", r.heard());
        });
        test("짧은 폰 소리는 듣던 말을 끊지 않는다", () -> {
            Room r = new Room().play("________가나").loud(2).play("다라_________");
            eq("가나!!다라", r.heard());
        });
        test("측정값이 0.5초 늦게 내려가도 0.5초 안의 소리로는 쉬지 않는다", () -> {
            PhoneSound s = new PhoneSound();
            for (int i = 0; i < 10; i++) s.beat(true);
            for (int i = 0; i < 10; i++) {
                no(s.rest());
                s.beat(false);
            }
        });
        test("소리가 0.5초 넘게 이어지면 쉬고, 1초 조용하면 다시 듣는다", () -> {
            PhoneSound s = new PhoneSound();
            for (int i = 0; i < 10; i++) s.beat(true);
            no(s.rest());
            s.beat(true);
            yes(s.rest());
            for (int i = 0; i < 9; i++) s.beat(false);
            yes(s.rest());
            s.beat(true);
            for (int i = 0; i < 9; i++) s.beat(false);
            yes(s.rest());
            s.beat(false);
            no(s.rest());
        });
        test("띄엄띄엄 나는 짧은 소리로는 쉬지 않는다", () -> {
            PhoneSound s = new PhoneSound();
            for (int i = 0; i < 40; i++) {
                s.beat(i % 4 < 2);
                no(s.rest());
            }
        });
        test("무음의 특별한 값과 아주 작은 소리는 소리로 보지 않는다", () -> {
            no(PhoneSound.loud(-9600));
            no(PhoneSound.loud(-12300));
            no(PhoneSound.loud(-8000));
            yes(PhoneSound.loud(-7999));
        });
    }

    static void beats(Talk t, int n) { for (int i = 0; i < n; i++) t.beat(false); }

    static void joining() {
        test("마지막 소리 뒤 1.5초가 지나면 보낸다", () -> {
            Talk t = new Talk();
            t.beat(true);
            t.said("크롬 열어 줘");
            beats(t, 14);
            no(t.ready(false));
            beats(t, 1);
            yes(t.ready(false));
            eq("크롬 열어 줘", t.take());
            no(t.ready(false));
            eq("", t.line());
        });
        test("그 안에 이어진 말은 한 요청으로 합친다", () -> {
            Talk t = new Talk();
            t.said("크롬 열고");
            beats(t, 10);
            t.beat(true);
            beats(t, 14);
            t.said("뉴스 찾아 줘");
            no(t.ready(false));
            beats(t, 1);
            eq("크롬 열고 뉴스 찾아 줘", t.take());
        });
        test("말이나 인식이 진행 중이면 기다린다", () -> {
            Talk t = new Talk();
            t.said("크롬");
            beats(t, 30);
            no(t.ready(true));
            yes(t.ready(false));
        });
        test("들은 글이 없으면 보낼 것이 없다", () -> {
            Talk t = new Talk();
            beats(t, 30);
            no(t.ready(false));
            t.partial("크롬");
            no(t.ready(false));
        });
        test("바로 보내기를 누르면 1.5초를 기다리지 않고, 인식이 끝나는 대로 보낸다", () -> {
            Talk t = new Talk();
            t.beat(true);
            t.partial("크롬 열");
            t.hurry();
            no(t.ready(true));
            t.said("크롬 열어 줘");
            yes(t.ready(false));
            eq("크롬 열어 줘", t.take());
            t.beat(true);
            t.said("뉴스");
            no(t.ready(false));
        });
        test("바로 보내려던 말을 못 알아들었거나 버렸으면 다음 말은 다시 1.5초를 기다린다", () -> {
            Talk t = new Talk();
            t.hurry();
            yes(t.hurrying());
            no(t.ready(false));
            no(t.hurrying());
            t.beat(true);
            t.said("크롬");
            no(t.ready(false));
            t.hurry();
            t.drop();
            t.said("뉴스");
            no(t.ready(false));
        });
        test("보내는 사이에 새로 들리기 시작한 글은 지우지 않는다", () -> {
            Talk t = new Talk();
            t.said("크롬");
            t.partial("뉴스");
            t.hurry();
            eq("크롬", t.take());
            eq("뉴스", t.line());
        });
        test("듣는 중인 글은 앞말 뒤에 이어서 보여 준다", () -> {
            Talk t = new Talk();
            t.partial("크롬");
            eq("크롬", t.line());
            t.said("크롬 열고");
            eq("크롬 열고", t.line());
            t.partial("뉴스");
            eq("크롬 열고 뉴스", t.line());
            t.drop();
            eq("", t.line());
        });
        test("카드가 닫히면 들어 둔 글을 1.5초 더 보여 준 뒤 보낸다", () -> {
            Talk t = new Talk();
            t.said("크롬");
            beats(t, 50);
            t.again();
            no(t.ready(false));
            beats(t, 15);
            yes(t.ready(false));
        });
    }

    static final Route.To G = Route.To.GOOGLE, D = Route.To.DEVICE, NONE = Route.To.NONE;

    static Say say(int beats) {
        Say s = new Say();
        for (int i = 0; i < beats; i++) s.add(new byte[2], VOICE);
        return s;
    }

    static void route() {
        test("구글에 먼저 넣고, 실패하면 기기 안 인식기에 넣고, 그것도 실패하면 끝낸다", () -> {
            Route r = new Route(true, true);
            Say s = say(8);
            eq(G, r.next(s));
            r.failed(s, 7);
            eq(D, r.next(s));
            r.failed(s, 7);
            eq(NONE, r.next(s));
            eq(G, r.next(say(8)));
        });
        test("밀린 소리가 1.5초를 넘으면 구글을 건너뛴다", () -> {
            eq(G, new Route(true, true).next(say(15)));
            eq(D, new Route(true, true).next(say(16)));
            eq(G, new Route(true, false).next(say(16)));
        });
        test("기기 안 인식기에는 말이 끝난 뒤에 한꺼번에 넣는다", () -> {
            yes(Route.live(G));
            no(Route.live(D));
        });
        test("권한이나 언어로 거절하면 그 뒤로 다른 하나만 쓴다", () -> {
            for (int code : new int[]{9, 12, 13}) {
                Route r = new Route(true, true);
                Say s = say(8);
                r.next(s);
                r.failed(s, code);
                eq(D, r.next(s));
                r.failed(s, 7);
                eq(NONE, r.next(s));
                eq(D, r.next(say(8)));
                yes(r.usable());
            }
        });
        test("남은 것이 구글뿐이면 실패한 소리를 구글에 한 번 더 넣는다", () -> {
            Route r = new Route(true, true);
            Say s = say(30);
            eq(D, r.next(s));
            r.failed(s, 9);
            eq(G, r.next(s));
            r.failed(s, 7);
            eq(G, r.next(s));
            r.failed(s, 7);
            eq(NONE, r.next(s));
        });
        test("바쁘거나 끊긴 것이면 같은 인식기에 한 번만 다시 넣는다", () -> {
            for (int code : new int[]{8, 10, 11}) {
                Route r = new Route(true, true);
                Say s = say(8);
                eq(G, r.next(s));
                r.failed(s, code);
                eq(G, r.next(s));
                r.failed(s, code);
                eq(D, r.next(s));
                r.failed(s, code);
                eq(NONE, r.next(s));
            }
        });
        test("둘 다 거절하면 쓸 수 있는 것이 없다", () -> {
            Route r = new Route(true, false);
            Say s = say(8);
            r.next(s);
            r.failed(s, 9);
            eq(NONE, r.next(s));
            no(r.usable());
        });
        test("빈 글은 무시하고 마지막 글을 기억한다", () -> {
            Say s = say(1);
            no(s.heard(" "));
            yes(s.heard(" 크롬 "));
            no(s.heard(null));
            no(s.heard(""));
            eq("크롬", s.text());
            yes(s.any());
            s.restart();
            eq("", s.text());
            yes(s.any());
        });
    }

    static void stopWords() {
        test("멈추라는 말만 있으면 알아본다", () -> {
            for (String s : new String[]{"멈춰", "그만", "그만해", "중단", "정지", "스톱", "스탑", "멈춰요", "멈춰 줘", "멈춰 주세요", "멈추세요",
                    "그만하세요", "그만해 주세요", "중단해", "중단해 줘", "정지하세요", "그만 그만", "멈춰 멈춰!", "그만, 멈춰.", " 그만. "}) {
                if (!StopWord.only(s)) throw new AssertionError(s);
            }
        });
        test("다른 말이 섞이면 보통 요청이다", () -> {
            for (String s : new String[]{"", " ", "음악 멈춰 줘", "그만 때려", "정지 화면 찾아 줘", "중단된 앱 열어 줘", "그만두는 방법", "스톱워치", "멈추지 마"}) {
                if (StopWord.only(s)) throw new AssertionError(s);
            }
        });
    }

    static void micWords() {
        test("마이크를 켜라는 말과 끄라는 말만 있으면 알아본다", () -> {
            for (boolean waiting : new boolean[]{true, false}) {
                for (String s : new String[]{"마이크 켜", "마이크 켜 줘", "마이크켜줘요", "마이크 좀 켜 주세요.", "마이크를 다시 켜", "듣기 켜", "마이 크 켜!",
                        "이제 마이크 켜", "마이크로 켜", "마이크 켜 마이크 켜", " 어, 마이크 켜라 "}) {
                    if (MicWord.of(s, waiting) != MicWord.ON) throw new AssertionError(s);
                }
                for (String s : new String[]{"마이크 꺼", "마이크 꺼 줘", "마이크를 꺼 주세요", "이제 마이크 꺼.", "듣기 꺼", "마이크 끄자", "마이크 좀 꺼라"}) {
                    if (MicWord.of(s, waiting) != MicWord.OFF) throw new AssertionError(s);
                }
            }
        });
        test("켜인지 꺼인지 모를 글은 지금과 반대로 바꾸라는 말로 본다", () -> {
            for (String s : new String[]{"마이크 커", "마이크 껴 줘"}) {
                eq(MicWord.ON, MicWord.of(s, true));
                eq(MicWord.OFF, MicWord.of(s, false));
            }
        });
        test("다른 말이 섞이면 마이크를 켜거나 끄라는 말이 아니다", () -> {
            for (String s : new String[]{"", " ", "마이크", "켜", "꺼", "불 꺼 줘", "마이크 켜는 법", "마이크 꺼짐", "블루투스 마이크 꺼 줘", "마이크 켜고 크롬 열어 줘",
                    "마이크 꺼 마이크 켜", "마이크 끄지 마", "마이크 켜지 마", "듣기 평가 켜 줘", "마이크 소리가 커"}) {
                eq(MicWord.NONE, MicWord.of(s, true));
                eq(MicWord.NONE, MicWord.of(s, false));
            }
        });
    }

    static void rest() {
        test("쉬는 까닭이 여럿이면 앞의 것을 보여 주고, 사라지면 다시 듣는다", () -> {
            Rest r = new Rest();
            no(r.see(EnumSet.noneOf(Rest.Why.class), 0));
            yes(r.see(EnumSet.of(Rest.Why.SOUND, Rest.Why.CALL), 0));
            eq(Rest.Why.CALL, r.why());
            eq("통화가 끝나면 다시 듣습니다", r.why().note);
            no(r.see(EnumSet.of(Rest.Why.CALL), 0));
            yes(r.see(EnumSet.of(Rest.Why.SOUND), 0));
            eq("소리가 그치면 다시 듣습니다", r.why().note);
            yes(r.see(EnumSet.noneOf(Rest.Why.class), 0));
            eq(null, r.why());
            r.see(EnumSet.of(Rest.Why.OTHER), 0);
            eq("다른 앱이 마이크를 쓰고 있습니다", r.why().note);
        });
        test("카드, 창, 화면, 연결 끊김은 안내를 따로 띄우지 않는다", () -> {
            for (Rest.Why w : new Rest.Why[]{Rest.Why.CARD, Rest.Why.WINDOW, Rest.Why.SCREEN, Rest.Why.OFFLINE}) eq("", w.note);
        });
    }

    static void rest2() {
        test("화면이 꺼지거나 잠긴 채 30분이 지나면 끈다", () -> {
            Rest r = new Rest();
            EnumSet<Rest.Why> dark = EnumSet.of(Rest.Why.CARD, Rest.Why.SCREEN);
            r.see(dark, 1000);
            r.see(dark, 900_000);
            no(r.over(1000 + 30 * 60_000 - 1));
            yes(r.over(1000 + 30 * 60_000));
        });
        test("30분 안에 풀리면 처음부터 다시 센다. 다른 까닭으로는 끄지 않는다", () -> {
            Rest r = new Rest();
            r.see(EnumSet.of(Rest.Why.SCREEN), 0);
            r.see(EnumSet.of(Rest.Why.CALL), 1_000_000);
            no(r.over(9_000_000));
            r.see(EnumSet.of(Rest.Why.SCREEN), 9_000_000);
            no(r.over(9_000_001));
        });
        test("사건은 최근 40개만 두고 오래된 것부터 버린다", () -> {
            Trail t = new Trail();
            for (int i = 0; i < 45; i++) t.add("사건" + i);
            eq(40, t.all().size());
            eq("사건5", t.all().get(0));
            eq("사건44", t.all().get(39));
        });
    }

    static void fold() {
        test("읽을 시간은 6초에 글자마다 0.1초를 더하고 30초를 넘지 않는다", () -> {
            eq(6000L, Fold.readMs(""));
            eq(7000L, Fold.readMs("0123456789"));
            eq(30_000L, Fold.readMs("가".repeat(500)));
        });
        test("읽을 시간이 지나면 접고, 펴면 다시 센다", () -> {
            Fold f = new Fold();
            f.shown("r1", "0123456789", 100);
            f.shown("r1", "0123456789", 5000);
            no(f.due(7099));
            no(f.folded("r1"));
            yes(f.due(7100));
            yes(f.folded("r1"));
            f.unfold();
            no(f.folded("r1"));
            f.shown("r1", "0123456789", 20_000);
            no(f.due(26_999));
            yes(f.due(27_000));
        });
        test("카드를 만지면 시간을 다시 센다", () -> {
            Fold f = new Fold();
            f.shown("r1", "", 0);
            f.touch(5000);
            no(f.due(10_999));
            yes(f.due(11_000));
        });
        test("다른 것에 가렸다가 다시 보이면 처음부터 센다", () -> {
            Fold f = new Fold();
            f.shown("r1", "", 0);
            f.away();
            no(f.due(60_000));
            f.shown("r1", "", 60_000);
            no(f.due(65_999));
        });
        test("새 답은 접힌 채로 오지 않는다", () -> {
            Fold f = new Fold();
            f.shown("r1", "", 0);
            f.due(6000);
            no(f.folded("r2"));
        });
    }

    static Screen see(PhoneState p, boolean down, Outbox o, String heard, String note, boolean folded) {
        return Screen.of(p, down, o, "", "", false, heard, note, folded);
    }

    static void shown() {
        Outbox none = new Outbox();
        String done = "{\"id\":\"r1\",\"text\":\"끝\",\"at\":1}";
        test("듣는 중인 글은 카드 다음이고 나머지보다 먼저다", () -> {
            Outbox failed = Outbox.load("{\"text\":\"가\",\"rid\":\"r1\",\"reason\":\"\"}"), sending = sent();
            eq(Screen.Kind.CONFIRM, see(st("working", "[]", false, CARD, "null"), false, none, "크롬", "", false).kind);
            eq(Screen.Kind.UNSENT, see(null, false, failed, "크롬", "", false).kind);
            eq(Screen.Kind.HEARD, see(st("ready", "[]", false, "null", done), false, sending, "크롬", "", false).kind);
            eq("크롬", see(null, true, none, "크롬", "", false).text);
        });
        test("확인 카드는 새 요청을 보내는 동안에도 가려지지 않는다", () -> eq(Screen.Kind.CONFIRM,
                see(st("working", "[]", false, CARD, "null"), false, sent(), "크롬", "", false).kind));
        test("일하는 동안에는 듣는 중인 글 옆에도 중단이 있다", () -> {
            yes(see(st("working", "[]", false, "null", "null"), false, none, "크롬", "", false).canStop);
            no(see(st("ready", "[]", false, "null", "null"), false, none, "크롬", "", false).canStop);
            no(see(st("working", "[]", true, "null", "null"), false, none, "크롬", "", false).canStop);
            no(see(st("working", "[]", false, "null", "null"), true, none, "크롬", "", false).canStop);
        });
        test("안내는 카드와 듣는 중인 글 다음이고 나머지보다 먼저다", () -> {
            PhoneState card = st("working", "[]", false, CARD, "null"), answer = st("ready", "[]", false, "null", done);
            eq(Screen.Kind.CONFIRM, see(card, false, none, "", "안내", false).kind);
            eq(Screen.Kind.UNSENT, see(null, false, Outbox.load("{\"text\":\"가\",\"rid\":\"r1\",\"reason\":\"\"}"), "", "안내", false).kind);
            eq("크롬", see(answer, false, none, "크롬", "안내", false).text);
            eq("안내", see(answer, false, none, "", "안내", false).text);
            eq("안내", see(answer, false, none, "", "안내", true).text);
            eq("안내", see(answer, false, sent(), "", "안내", false).text);
            eq("안내", see(null, true, none, "", "안내", false).text);
            eq(Screen.Kind.LINE, see(null, false, none, "", "안내", false).kind);
        });
        test("일하는 동안에는 안내 옆에도 중단이 있다", () -> {
            Screen s = see(st("working", "[]", false, "null", "null"), false, none, "", "안내", false);
            eq("안내", s.text);
            yes(s.canStop);
            no(see(st("ready", "[]", false, "null", "null"), false, none, "", "안내", false).canStop);
            no(see(st("working", "[]", true, "null", "null"), false, none, "", "안내", false).canStop);
        });
        test("들은 말을 함께 보일 줄은 보내는 중과 일하는 중의 문구뿐이다", () -> {
            yes(see(st("ready", "[]", false, "null", "null"), false, sent(), "", "", false).doing);
            yes(see(st("working", "[]", false, "null", "null"), false, none, "", "", false).doing);
            yes(see(st("working", "[]", true, "null", "null"), false, none, "", "", false).doing);
            yes(see(st("blocked", "[]", false, "null", "null"), false, none, "", "", false).doing);
            no(see(st("working", "[]", false, "null", "null"), false, none, "", "안내", false).doing);
            no(see(st("working", "[]", false, "null", "null"), false, none, "크롬", "", false).doing);
            no(see(st("working", "[]", false, "null", "null"), true, none, "", "", false).doing);
            no(see(st("ready", "[]", false, "null", done), false, none, "", "", false).doing);
        });
        test("들은 말은 일이 끝날 때까지 남고, 끝나면 지워진다", () -> {
            Asked a = new Asked();
            eq("", a.text());
            a.sent("크롬 열어 줘", false);
            a.see(true);
            eq("크롬 열어 줘", a.text());
            a.see(false);
            eq("", a.text());
        });
        test("일하는 도중에 들린 말은 시킨 말을 바꾸지 않는다", () -> {
            Asked a = new Asked();
            a.sent("크롬 열어 줘", false);
            a.sent("옆 사람의 말", true);
            eq("크롬 열어 줘", a.text());
            a.see(false);
            a.sent("옆 사람의 말", true);
            eq("", a.text());
        });
        test("접은 답은 맨 뒤다", () -> {
            eq("생각하는 중", see(st("working", "[]", false, "null", done), false, none, "", "", true).text);
            eq(Screen.Kind.FOLDED, see(st("ready", "[]", false, "null", done), false, none, "", "", true).kind);
        });
        test("닫은 답은 접힌 단추로도 남지 않는다", () -> eq(Screen.Kind.IDLE,
                Screen.of(st("ready", "[]", false, "null", done), false, none, "", "r1", false, "", "", true).kind));
        test("말로 한 요청이라는 표시는 저장했다 불러와도 남고, 다시 보낼 때도 같다", () -> {
            Outbox o = new Outbox();
            o.put("가", true, "r1", 0);
            eq("{\"text\":\"가\",\"rid\":\"r1\",\"voice\":true}", o.json());
            Outbox again = Outbox.load(o.save());
            again.retry(10);
            eq("{\"text\":\"가\",\"rid\":\"r1\",\"voice\":true}", again.json());
            Outbox typed = new Outbox();
            typed.put("나", false, "r2", 0);
            eq("{\"text\":\"나\",\"rid\":\"r2\"}", typed.json());
            eq("{\"text\":\"가\",\"rid\":\"r1\"}", Outbox.load("{\"text\":\"가\",\"rid\":\"r1\",\"reason\":\"\"}").json());
        });
    }
}

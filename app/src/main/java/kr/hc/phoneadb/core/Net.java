package kr.hc.phoneadb.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** 폰adb JSON 주소를 부른다. */
public final class Net {
    private static final int MAX_BODY = 256 * 1024;

    public static final class Reply {
        public final int code;
        public final String body;

        public Reply(int code, String body) {
            this.code = code;
            this.body = body;
        }

        private Object raw(String key) {
            try {
                return PhoneState.map(Json.parse(body)).get(key);
            } catch (BadReply e) {
                return null;
            }
        }

        public boolean ok() { return code == 200 && Boolean.TRUE.equals(raw("ok")); }

        public String field(String key) { return raw(key) instanceof String ? (String) raw(key) : ""; }

        public String error() {
            String e = field("error");
            return e.isEmpty() ? "서버가 알 수 없는 답을 보냈습니다(" + code + ")." : e;
        }
    }

    private final String base;

    public Net(String base) { this.base = base; }

    public Reply get(String path) throws IOException { return call(path, null); }

    public Reply post(String path, String json) throws IOException { return call(path, json.getBytes(StandardCharsets.UTF_8)); }

    @SuppressWarnings("deprecation")
    private Reply call(String path, byte[] body) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + path).openConnection();
        try {
            c.setConnectTimeout(5000);
            c.setReadTimeout(body == null ? 5000 : 20000);
            c.setInstanceFollowRedirects(false);
            c.setUseCaches(false);
            // 재사용한 연결이 끊기면 자바가 POST 를 몰래 한 번 더 보낸다. 연결을 새로 열고 길이를 고정해 막는다.
            c.setRequestProperty("Connection", "close");
            if (body != null) {
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(body.length);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream out = c.getOutputStream()) {
                    out.write(body);
                }
            }
            int code = c.getResponseCode();
            return new Reply(code, read(code < 400 ? c.getInputStream() : c.getErrorStream()));
        } finally {
            c.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream from = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = from.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > MAX_BODY) throw new IOException("답이 너무 큽니다.");
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

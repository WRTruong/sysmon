package vn.edu.sysmon.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import vn.edu.sysmon.protocol.Metric;
import vn.edu.sysmon.protocol.Protocol;

/**
 * Kiểm tra bắt tay HELLO của AgentServer: token đúng/sai/thiếu, token rỗng,
 * bản tin trả về đúng 5 trường, nhiều monitor cùng lúc và monitor im lặng.
 *
 * <p>Không dùng thư viện test ngoài (JUnit sẽ là dependency thứ hai), nên đây là lớp có
 * main(). Chạy sau khi build:
 * <pre>
 * mvn -q package
 * java -cp "target/classes;target/test-classes" vn.edu.sysmon.agent.AgentHandshakeTest
 * </pre>
 * (trên Linux/macOS dùng dấu ':' thay cho ';')
 */
public final class AgentHandshakeTest {

    private static final String AGENT_NAME = "may-T";
    private static final String TOKEN = "abc123";
    /** Đủ dài để không bị timeout khi agent chờ tới chu kỳ gửi kế tiếp. */
    private static final int READ_TIMEOUT_MS = 10_000;

    private AgentHandshakeTest() {
    }

    public static void main(String[] args) throws Exception {
        testValidTokenGetsMetric();
        testWrongTokenIsClosed();
        testBadHelloIsClosed();
        testEmptyTokenAcceptsAnyHello();
        testTwoMonitorsAndOneLeaves();
        testAbruptDisconnectDuringSend();
        testAgentCloseDisconnectsMonitors();
        testOversizedGarbageLine();
        testMegabyteLineWithoutNewline();
        testSlowHandshakeHitsTotalDeadline();
        testSilentClientIsClosed();
        System.out.println("OK: bắt tay agent đúng (token, sai token, thiếu HELLO, 2 monitor, "
                + "ngắt đột ngột, agent tắt, dòng rác 100 KB, dòng 5 MB không xuống dòng, "
                + "HELLO gửi nhỏ giọt, timeout)");
    }

    /** Token đúng: nhận bản tin JSON đủ 5 trường của đúng agent này. */
    private static void testValidTokenGetsMetric() throws Exception {
        int port = freePort();
        try (AgentServer server = start(port, TOKEN);
                Client client = connect(port)) {
            client.say("HELLO " + TOKEN);
            Metric metric = client.readMetric();
            if (!AGENT_NAME.equals(metric.getAgentId())) {
                fail("agentId phải là " + AGENT_NAME + ", nhận được " + metric.getAgentId());
            }
            if (metric.getConn() != 1) {
                fail("conn phải là 1 khi có 1 monitor, nhận được " + metric.getConn());
            }
            System.out.println("Đúng token: nhận bản tin " + metric);
        }
    }

    /** Sai token: agent phải đóng kết nối, client đọc được ngay dấu kết thúc (null). */
    private static void testWrongTokenIsClosed() throws Exception {
        int port = freePort();
        try (AgentServer server = start(port, TOKEN);
                Client client = connect(port)) {
            client.say("HELLO sai-token");
            client.expectClosed("sai token");
            System.out.println("Sai token: bị đóng kết nối");
        }
    }

    /** Không gửi HELLO, gửi dòng rỗng, gửi lệnh khác: đều bị đóng kết nối. */
    private static void testBadHelloIsClosed() throws Exception {
        String[] badHellos = {"", "HELLOX " + TOKEN, "GET / HTTP/1.0", "HELLO"};
        for (String bad : badHellos) {
            int port = freePort();
            try (AgentServer server = start(port, TOKEN);
                    Client client = connect(port)) {
                client.say(bad);
                client.expectClosed("bắt tay sai (\"" + bad + "\")");
            }
        }
        System.out.println("Thiếu HELLO / sai lệnh: bị đóng kết nối");
    }

    /** Agent để trống token: chấp nhận HELLO không kèm token và HELLO kèm token bất kỳ. */
    private static void testEmptyTokenAcceptsAnyHello() throws Exception {
        int port = freePort();
        try (AgentServer server = start(port, "");
                Client s1 = connect(port);
                Client s2 = connect(port)) {
            s1.say("HELLO");
            s1.readMetric();
            s2.say("HELLO bat-ky");
            Metric metric = s2.readMetric();
            if (metric.getConn() != 2) {
                fail("conn phải là 2 khi có 2 monitor, nhận được " + metric.getConn());
            }
            System.out.println("Token rỗng: chấp nhận mọi HELLO");
        }
    }

    /** 2 monitor cùng lúc: conn = 2; đóng 1 monitor: conn giảm về 1 ở monitor còn lại. */
    private static void testTwoMonitorsAndOneLeaves() throws Exception {
        int port = freePort();
        try (AgentServer server = start(port, TOKEN);
                Client s1 = connect(port);
                Client s2 = connect(port)) {
            s1.say("HELLO " + TOKEN);
            s2.say("HELLO " + TOKEN);
            s1.readMetric();
            s2.readMetric();
            Metric both = s1.readUntilConn(2, 3);
            if (both == null) {
                fail("monitor 1 không thấy conn = 2");
            }
            s1.close();
            Metric after = s2.readUntilConn(1, 6);
            if (after == null) {
                fail("monitor 2 không thấy conn giảm về 1 sau khi monitor 1 ngắt");
            }
            System.out.println("2 monitor: conn = 2 rồi còn 1 sau khi 1 monitor ngắt");
        }
    }

    /** 1 monitor ngắt đột ngột (RST) khi agent đang gửi: monitor còn lại vẫn nhận đều, conn về 1. */
    private static void testAbruptDisconnectDuringSend() throws Exception {
        int port = freePort();
        try (AgentServer server = start(port, TOKEN)) {
            try (Client s1 = connect(port); Client s2 = connect(port)) {
                s1.say("HELLO " + TOKEN);
                s2.say("HELLO " + TOKEN);
                s1.readMetric();
                s2.readMetric();
                // Đóng kiểu RST ngay sau bản tin đầu, không chờ agent gửi xong
                s1.socket.setSoLinger(true, 0);
                s1.close();
                // Monitor 2 vẫn nhận liên tiếp bản tin và thấy conn giảm về 1
                s2.readMetric();
                s2.readMetric();
                Metric after = s2.readUntilConn(1, 6);
                if (after == null) {
                    fail("monitor 2 không thấy conn = 1 sau khi monitor 1 ngắt đột ngột");
                }
            }
            // Agent vẫn phục vụ monitor mới bình thường
            try (Client s3 = connect(port)) {
                s3.say("HELLO " + TOKEN);
                Metric metric = s3.readMetric();
                if (metric.getConn() != 1) {
                    fail("conn phải là 1 khi chỉ còn monitor mới, nhận được " + metric.getConn());
                }
            }
            System.out.println("Ngắt đột ngột khi đang gửi: monitor khác không bị ảnh hưởng");
        }
    }

    /** Agent tắt: các monitor đang mở phải thấy kết nối đóng ngay, không treo chờ mãi. */
    private static void testAgentCloseDisconnectsMonitors() throws Exception {
        int port = freePort();
        AgentServer server = start(port, TOKEN);
        try (Client s1 = connect(port); Client s2 = connect(port)) {
            s1.say("HELLO " + TOKEN);
            s2.say("HELLO " + TOKEN);
            s1.readMetric();
            s2.readMetric();
            server.close();
            s1.expectClosed("agent tắt");
            s2.expectClosed("agent tắt");
        }
        System.out.println("Agent tắt: monitor thấy kết nối đóng ngay");
    }

    /** Gửi 100 KB rác không xuống dòng, có xuống dòng: agent không treo và vẫn phục vụ monitor thật. */
    private static void testOversizedGarbageLine() throws Exception {
        String junk = "A".repeat(100_000);
        int port = freePort();
        try (AgentServer server = start(port, TOKEN)) {
            try (Client c = connect(port)) {
                c.sayRaw(junk);
                long start = System.currentTimeMillis();
                c.expectClosed("dòng rác 100 KB không có \\n");
                long elapsed = System.currentTimeMillis() - start;
                if (elapsed > 9_000L) {
                    fail("agent quá chậm đóng dòng rác: " + elapsed + " ms");
                }
            }
            try (Client c = connect(port)) {
                c.sayRaw(junk + "\n");
                c.expectClosed("dòng rác 100 KB có \\n");
            }
            try (Client c = connect(port)) {
                c.say("HELLO " + TOKEN);
                Metric metric = c.readMetric();
                if (!AGENT_NAME.equals(metric.getAgentId())) {
                    fail("agent trả sai agentId sau dòng rác: " + metric);
                }
            }
            System.out.println("Dòng rác 100 KB: agent đóng kết nối, không treo");
        }
    }

    /**
     * Dòng vài MB không có '\n': agent phải cắt ngay ở giới hạn 256 ký tự và đóng kết nối,
     * không giữ cả dòng trong RAM rồi mới chờ hết timeout.
     */
    private static void testMegabyteLineWithoutNewline() throws Exception {
        final int junkBytes = 5 * 1024 * 1024;
        int port = freePort();
        try (AgentServer server = start(port, TOKEN)) {
            long start = System.currentTimeMillis();
            Socket socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            try {
                OutputStream out = socket.getOutputStream();
                byte[] chunk = new byte[64 * 1024];
                Arrays.fill(chunk, (byte) 'A');
                for (int sent = 0; sent < junkBytes; sent += chunk.length) {
                    out.write(chunk);
                    out.flush();
                }
            } catch (IOException ignored) {
                // Agent đóng kết nối khi thấy dòng quá dài — đúng như mong đợi
            }
            int end;
            try {
                end = socket.getInputStream().read();
            } catch (SocketException e) {
                // Agent đóng khi client còn gửi dữ liệu → kết nối bị reset (RST): cũng là đã đóng
                end = -1;
            }
            long elapsed = System.currentTimeMillis() - start;
            socket.close();
            if (end != -1) {
                fail("agent phải đóng kết nối với dòng quá dài, nhưng đọc được byte " + end);
            }
            if (elapsed >= Protocol.HANDSHAKE_TIMEOUT_MS - 500L) {
                fail("agent chờ tới timeout (" + elapsed + " ms) thay vì cắt dòng quá dài ngay");
            }
            // Agent vẫn phục vụ monitor thật bình thường sau đó
            try (Client c = connect(port)) {
                c.say("HELLO " + TOKEN);
                Metric metric = c.readMetric();
                if (!AGENT_NAME.equals(metric.getAgentId())) {
                    fail("agent trả sai agentId sau dòng quá dài: " + metric);
                }
            }
            System.out.println("Dòng 5 MB không xuống dòng: agent đóng sau " + elapsed + " ms, không chờ timeout");
        }
    }

    /**
     * Gửi từng ký tự của HELLO cách nhau 700 ms: mỗi lần đọc không quá timeout nhưng tổng
     * thời gian vượt 5 s, nên agent phải đóng đúng hạn chót tổng tính từ lúc nhận kết nối.
     */
    private static void testSlowHandshakeHitsTotalDeadline() throws Exception {
        final String hello = "HELLO " + TOKEN + "\n";
        int port = freePort();
        try (AgentServer server = start(port, TOKEN)) {
            long start = System.currentTimeMillis();
            Socket socket = new Socket(InetAddress.getLoopbackAddress(), port);
            socket.setSoTimeout(READ_TIMEOUT_MS);
            Thread sender = new Thread(() -> {
                try {
                    OutputStream out = socket.getOutputStream();
                    for (int i = 0; i < hello.length(); i++) {
                        out.write(hello.charAt(i));
                        out.flush();
                        Thread.sleep(700L);
                    }
                } catch (IOException | InterruptedException ignored) {
                    // Agent đã đóng kết nối (đúng như mong đợi) hoặc test đã xong
                }
            }, "slow-hello-sender");
            sender.setDaemon(true);
            sender.start();
            int b;
            try {
                b = socket.getInputStream().read();
            } catch (SocketException e) {
                // Agent đóng lúc sender còn gửi → kết nối bị reset (RST): cũng là đã đóng
                b = -1;
            }
            long elapsed = System.currentTimeMillis() - start;
            socket.close();
            if (b != -1) {
                fail("agent phải đóng kết nối với HELLO gửi nhỏ giọt, nhưng đọc được byte " + b);
            }
            if (elapsed < Protocol.HANDSHAKE_TIMEOUT_MS - 500L) {
                fail("agent đóng quá sớm: " + elapsed + " ms");
            }
            if (elapsed > Protocol.HANDSHAKE_TIMEOUT_MS + 2000L) {
                fail("agent không áp hạn chót tổng 5 s: đóng sau " + elapsed + " ms");
            }
            System.out.println("HELLO gửi nhỏ giọt: agent đóng sau " + elapsed + " ms (hạn chót tổng 5 s)");
        }
    }

    /** Mở socket mà không gửi gì: agent phải đóng sau HANDSHAKE_TIMEOUT_MS. */
    private static void testSilentClientIsClosed() throws Exception {
        int port = freePort();
        long start = System.currentTimeMillis();
        try (AgentServer server = start(port, TOKEN);
                Client client = connect(port)) {
            client.expectClosed("monitor im lặng");
        }
        long elapsed = System.currentTimeMillis() - start;
        if (elapsed < Protocol.HANDSHAKE_TIMEOUT_MS - 500L) {
            fail("phải chờ ít nhất " + Protocol.HANDSHAKE_TIMEOUT_MS + " ms mới đóng, chỉ chờ " + elapsed + " ms");
        }
        System.out.println("Monitor im lặng: bị đóng sau " + elapsed + " ms");
    }

    // ------------------------------------------------------------------
    // Tiện ích
    // ------------------------------------------------------------------

    /** Lấy một cổng trống (đóng ngay sau khi lấy số). Đủ dùng để test trên 1 máy. */
    private static int freePort() throws IOException {
        try (ServerSocket probe = new ServerSocket(0)) {
            return probe.getLocalPort();
        }
    }

    private static AgentServer start(int port, String token) throws IOException {
        AgentServer server = new AgentServer(AGENT_NAME, port, token);
        server.start();
        return server;
    }

    private static Client connect(int port) throws IOException {
        return new Client(port);
    }

    /** Một monitor giả trong test: giữ đúng một reader cho socket để không mất dòng đã đọc trước. */
    private static final class Client implements AutoCloseable {

        private final Socket socket;
        private final BufferedReader in;
        private final PrintWriter out;

        private Client(int port) throws IOException {
            this.socket = new Socket(InetAddress.getLoopbackAddress(), port);
            this.socket.setSoTimeout(READ_TIMEOUT_MS);
            this.socket.setTcpNoDelay(true);
            this.in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            this.out = new PrintWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));
        }

        private void say(String line) {
            out.print(line + "\n");
            out.flush();
        }

        private void sayRaw(String raw) {
            out.print(raw);
            out.flush();
        }

        private Metric readMetric() throws Exception {
            String line = in.readLine();
            if (line == null) {
                fail("kết nối bị đóng trước khi nhận được bản tin");
            }
            return Metric.fromJson(line);
        }

        /** Đọc tối đa maxLines bản tin, trả về bản tin đầu tiên có conn = wanted; hết thì null. */
        private Metric readUntilConn(int wanted, int maxLines) throws Exception {
            for (int i = 0; i < maxLines; i++) {
                String line = in.readLine();
                if (line == null) {
                    fail("kết nối bị đóng khi đang chờ conn = " + wanted);
                }
                Metric metric = Metric.fromJson(line);
                if (metric.getConn() == wanted) {
                    return metric;
                }
            }
            return null;
        }

        /** Đọc tới khi gặp dấu kết thúc kết nối (null). Quá READ_TIMEOUT_MS thì báo lỗi. */
        private void expectClosed(String context) throws IOException {
            try {
                String line = in.readLine();
                if (line != null) {
                    fail("phải đóng kết nối với " + context + ", nhưng vẫn nhận được: " + line);
                }
            } catch (SocketTimeoutException e) {
                fail("không đóng kết nối với " + context + " trong " + READ_TIMEOUT_MS + " ms");
            } catch (SocketException e) {
                // Agent đóng lúc client còn gửi dữ liệu → kết nối bị reset (RST): cũng là đã đóng
            }
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }

    private static void fail(String message) {
        System.err.println("THẤT BẠI: " + message);
        System.exit(1);
    }
}

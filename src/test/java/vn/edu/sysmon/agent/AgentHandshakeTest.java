package vn.edu.sysmon.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;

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
        testSilentClientIsClosed();
        System.out.println("OK: bắt tay agent đúng (token, sai token, thiếu HELLO, 2 monitor, timeout)");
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

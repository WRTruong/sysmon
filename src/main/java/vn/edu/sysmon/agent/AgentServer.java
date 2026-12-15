package vn.edu.sysmon.agent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import vn.edu.sysmon.protocol.Metric;
import vn.edu.sysmon.protocol.Protocol;

/**
 * Agent Server: chạy trên máy bị giám sát, mở cổng TCP, chờ monitor kết nối rồi
 * gửi bản tin chỉ số mỗi {@link Protocol#SEND_INTERVAL_MS} milliseconds.
 *
 * <p>Luồng (thread) trong lớp này:
 * <ul>
 *   <li>acceptLoop — một thread duy nhất gọi accept() liên tục;</li>
 *   <li>handleClient — mỗi monitor một thread riêng trong cached thread pool; thread
 *       này làm bắt tay HELLO rồi ngồi chờ để phát hiện monitor ngắt kết nối;</li>
 *   <li>broadcastLoop — một thread đo chỉ số và ghi ra tất cả socket đang mở.</li>
 * </ul>
 */
public final class AgentServer implements AutoCloseable {

    private final String agentName;
    private final int port;
    private final String token;

    /** Độ dài tối đa của dòng HELLO (ký tự, chưa tính xuống dòng) — đủ cho "HELLO <token>". */
    private static final int MAX_HELLO_LENGTH = 256;

    private final CopyOnWriteArrayList<ClientSession> clients = new CopyOnWriteArrayList<>();
    private final AtomicInteger activeConnections = new AtomicInteger();
    private final ExecutorService clientPool = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "agent-client");
        thread.setDaemon(true);
        return thread;
    });

    private volatile boolean running;
    private ServerSocket serverSocket;
    private HeartbeatSender heartbeat;
    private MetricCollector collector;

    /**
     * @param agentName tên agent (từ --name)
     * @param port      cổng TCP lắng nghe (từ --port)
     * @param token     token bắt tay (từ --token); rỗng nghĩa là không kiểm tra token
     */
    public AgentServer(String agentName, int port, String token) {
        this.agentName = agentName;
        this.port = port;
        this.token = token == null ? "" : token.trim();
    }

    /** Mở cổng và chạy các thread nền. Hàm trả về ngay, không chặn. */
    public void start() throws IOException {
        // Mở cổng TCP đúng một lần. backlog mặc định của ServerSocket là đủ cho đồ án.
        serverSocket = new ServerSocket(port);
        running = true;

        collector = new MetricCollector(agentName, activeConnections::get);
        heartbeat = new HeartbeatSender(agentName, this::clientAddresses);
        heartbeat.start();

        Thread acceptThread = new Thread(this::acceptLoop, "agent-accept");
        acceptThread.setDaemon(true);
        acceptThread.start();

        Thread broadcastThread = new Thread(this::broadcastLoop, "agent-broadcast");
        broadcastThread.setDaemon(true);
        broadcastThread.start();

        System.out.printf("[agent] %s lắng nghe TCP trên cổng %d, token: %s, chu kỳ gửi: %d ms%n",
                agentName, port, token.isEmpty() ? "không kiểm tra" : "có kiểm tra",
                Protocol.SEND_INTERVAL_MS);
    }

    // ------------------------------------------------------------------
    // Vòng accept
    // ------------------------------------------------------------------

    private void acceptLoop() {
        while (running) {
            try {
                // accept() CHẶN cho tới khi có monitor kết nối. Ở phía server không đặt
                // timeout: server phải chờ vô hạn, khác với client (client có timeout
                // kết nối để không treo khi agent tắt).
                Socket socket = serverSocket.accept();
                // Hạn chót tổng cho bước bắt tay, tính ngay từ lúc nhận kết nối
                long handshakeDeadlineNanos = System.nanoTime()
                        + Protocol.HANDSHAKE_TIMEOUT_MS * 1_000_000L;
                clientPool.submit(() -> handleClient(socket, handshakeDeadlineNanos));
            } catch (SocketException e) {
                // Xảy ra khi close() đóng ServerSocket để dừng server — không phải lỗi
                if (running) {
                    System.out.println("[agent] lỗi socket khi accept: " + e.getMessage());
                }
            } catch (IOException e) {
                System.out.println("[agent] lỗi accept: " + e.getMessage());
            }
        }
        System.out.println("[agent] đã dừng vòng accept");
    }

    // ------------------------------------------------------------------
    // Một monitor
    // ------------------------------------------------------------------

    private void handleClient(Socket socket, long handshakeDeadlineNanos) {
        String remote = String.valueOf(socket.getRemoteSocketAddress());
        ClientSession session = null;
        try {
            // setSoTimeout cho bước bắt tay: chặn trường hợp monitor mở socket mà không
            // gửi HELLO. Hạn chót TỔNG cho cả bước bắt tay (5 s từ lúc nhận kết nối) được
            // áp trong readHello(), nên gửi nhỏ giọt cũng không giữ thread quá hạn.
            socket.setSoTimeout(Protocol.HANDSHAKE_TIMEOUT_MS);
            socket.setTcpNoDelay(true);

            BufferedReader in = new BufferedReader(
                    new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            // Không bật autoflush: vòng gửi chỉ số tự gọi flush() sau mỗi bản tin.
            PrintWriter out = new PrintWriter(
                    new OutputStreamWriter(socket.getOutputStream(), StandardCharsets.UTF_8));

            HelloLine helloLine = readHello(in, socket, handshakeDeadlineNanos);
            if (helloLine.tooLong()) {
                // Dòng quá dài: không đọc tiếp, đóng ngay để không tốn RAM
                System.out.println("[agent] TỪ CHỐI " + remote + ": dòng HELLO dài hơn "
                        + MAX_HELLO_LENGTH + " ký tự — đóng kết nối");
                socket.close();
                return;
            }
            String hello = helloLine.line();
            if (!isValidHello(hello)) {
                // Ghi log rõ ràng rồi đóng socket: đây là toàn bộ phần "bảo mật" của đồ án
                System.out.println("[agent] TỪ CHỐI " + remote
                        + ": bắt tay sai hoặc thiếu token (nhận được: " + preview(hello) + ")");
                socket.close();
                return;
            }

            session = new ClientSession(socket, out, remote);
            clients.add(session);
            int total = activeConnections.incrementAndGet();
            System.out.println("[agent] " + remote + " bắt tay thành công — đang có " + total + " monitor");

            // Bắt tay xong thì BỎ timeout đọc: monitor không gửi thêm dữ liệu nào, ta chỉ
            // chờ nó đóng socket. Nếu giữ timeout của bước bắt tay, agent sẽ tự đóng
            // nhầm một kết nối vẫn đang khỏe sau mỗi HANDSHAKE_TIMEOUT_MS.
            socket.setSoTimeout(0);
            // Đọc và bỏ ký tự (không tích lũy vào bộ nhớ) để chỉ chờ tới khi monitor
            // đóng kết nối; dùng readLine() ở đây sẽ tốn RAM nếu monitor gửi dòng dài.
            while (running && in.read() != -1) {
                // chờ monitor ngắt kết nối
            }
        } catch (SocketTimeoutException e) {
            System.out.println("[agent] " + remote + " không gửi HELLO trong "
                    + Protocol.HANDSHAKE_TIMEOUT_MS + " ms — đóng kết nối");
        } catch (IOException e) {
            // Monitor tắt đột ngột là chuyện bình thường, chỉ ghi log ngắn
            System.out.println("[agent] " + remote + " ngắt kết nối: " + e.getMessage());
        } finally {
            if (session != null) {
                removeClient(session);
            } else {
                try {
                    socket.close();
                } catch (IOException ignored) {
                    // socket đã đóng
                }
            }
        }
    }

    /**
     * Đọc dòng HELLO từ monitor, tối đa {@link #MAX_HELLO_LENGTH} ký tự, trong hạn chót
     * tổng {@code deadlineNanos} (tính từ lúc agent nhận kết nối).
     *
     * <p>Không dùng {@code BufferedReader.readLine()} vì hàm đó đọc cả dòng vào bộ nhớ:
     * monitor gửi vài MB không có ký tự xuống dòng sẽ làm agent tốn RAM rồi mới hết
     * timeout. Ở đây agent đọc từng ký tự và dừng ngay khi vượt giới hạn.
     *
     * <p>Mỗi lần đọc chỉ chờ tối đa thời gian còn lại tới hạn chót tổng, nên monitor gửi
     * nhỏ giọt (mỗi ký tự cách nhau gần 5 s) cũng không giữ thread quá 5 s.
     */
    private static HelloLine readHello(BufferedReader in, Socket socket, long deadlineNanos)
            throws IOException {
        StringBuilder sb = new StringBuilder();
        while (true) {
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0) {
                throw new SocketTimeoutException("hết hạn chót bắt tay");
            }
            long remainingMs = (remainingNanos + 999_999L) / 1_000_000L;
            socket.setSoTimeout((int) Math.min(Integer.MAX_VALUE, remainingMs));
            int ch = in.read();
            if (ch == -1) {
                // Monitor đóng kết nối khi chưa gửi xong dòng
                return new HelloLine(null, false);
            }
            if (ch == '\n') {
                return new HelloLine(sb.toString(), false);
            }
            if (ch == '\r') {
                continue; // bỏ '\r' của kiểu xuống dòng CRLF
            }
            if (sb.length() >= MAX_HELLO_LENGTH) {
                return new HelloLine(null, true);
            }
            sb.append((char) ch);
        }
    }

    /** Kết quả đọc dòng HELLO: nội dung dòng, hoặc cờ dòng quá dài. */
    private record HelloLine(String line, boolean tooLong) {
    }

    /**
     * Cắt ngắn dòng HELLO trước khi in log: kết nối rác gửi dòng rất dài (vài trăm KB)
     * không được làm log phình to. Dòng dài hơn giới hạn thì chỉ in phần đầu kèm độ dài.
     */
    private static String preview(String hello) {
        final int max = 80;
        if (hello == null) {
            return "";
        }
        if (hello.length() <= max) {
            return hello;
        }
        return hello.substring(0, max) + "... (" + hello.length() + " ký tự)";
    }

    /**
     * Kiểm tra dòng bắt tay dạng {@code HELLO [token]}.
     * Agent không đặt token thì chấp nhận mọi monitor; có token thì phải khớp đúng.
     */
    private boolean isValidHello(String hello) {
        if (hello == null) {
            return false;
        }
        // Tách theo khoảng trắng để "HELLOX" không bị coi là lệnh HELLO hợp lệ
        String[] parts = hello.trim().split("\\s+", 2);
        if (!Protocol.HELLO_COMMAND.equals(parts[0])) {
            return false;
        }
        String received = parts.length == 2 ? parts[1].trim() : "";
        // So sánh token theo thời gian hằng số (không thoát sớm ở byte đầu khác nhau)
        // để không lộ token qua thời gian phản hồi.
        return token.isEmpty() || MessageDigest.isEqual(
                token.getBytes(StandardCharsets.UTF_8), received.getBytes(StandardCharsets.UTF_8));
    }

    private void removeClient(ClientSession session) {
        if (clients.remove(session)) {
            int total = activeConnections.decrementAndGet();
            System.out.println("[agent] " + session.remote + " đã ngắt — còn " + total + " monitor");
        }
        session.close();
    }

    // ------------------------------------------------------------------
    // Vòng gửi chỉ số
    // ------------------------------------------------------------------

    /**
     * Một thread đo chỉ số rồi ghi cho mọi monitor đang kết nối.
     *
     * <p>Ghi socket là thao tác chặn và Java không có write timeout: nếu một monitor
     * ngừng đọc (kết nối còn mở nhưng cửa sổ TCP đầy), lệnh ghi có thể chặn cả vòng gửi
     * của các monitor còn lại.
     * TODO(tv2): nếu cần chịu được monitor "treo" như vậy, tách hàng đợi + một luồng
     * gửi riêng cho từng monitor thay vì ghi tuần tự trong vòng lặp này.
     */
    private void broadcastLoop() {
        while (running) {
            try {
                Metric metric = collector.collect();
                for (ClientSession session : clients) {
                    // PrintWriter KHÔNG ném IOException (nó nuốt lỗi và bật cờ), nên lỗi
                    // ghi chỉ phát hiện được qua checkError() sau khi flush.
                    session.out.print(metric.toJson());
                    session.out.flush();
                    if (session.out.checkError()) {
                        System.out.println("[agent] không gửi được cho " + session.remote
                                + " — đóng kết nối");
                        removeClient(session);
                    }
                }
            } catch (RuntimeException e) {
                System.out.println("[agent] lỗi khi đo chỉ số: " + e.getMessage());
            }
            // Ngủ ngoài try: lần đo lỗi vẫn phải chờ đủ chu kỳ, tránh vòng lặp quay nóng.
            try {
                Thread.sleep(Protocol.SEND_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** Địa chỉ IP của các monitor đang kết nối, dùng cho HeartbeatSender. */
    private List<InetAddress> clientAddresses() {
        List<InetAddress> addresses = new ArrayList<>();
        for (ClientSession session : clients) {
            InetAddress address = session.socket.getInetAddress();
            if (address != null) {
                addresses.add(address);
            }
        }
        return addresses;
    }

    @Override
    public void close() {
        running = false;
        if (heartbeat != null) {
            heartbeat.stop();
        }
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // đóng cổng để acceptLoop thoát
            }
        }
        for (ClientSession session : clients) {
            session.close();
        }
        clients.clear();
        activeConnections.set(0);
        clientPool.shutdownNow();
        System.out.println("[agent] đã dừng");
    }

    /** Một monitor đã bắt tay thành công: socket + luồng ghi riêng của nó. */
    private static final class ClientSession {

        private final Socket socket;
        private final PrintWriter out;
        private final String remote;

        private ClientSession(Socket socket, PrintWriter out, String remote) {
            this.socket = socket;
            this.out = out;
            this.remote = remote;
        }

        private void close() {
            try {
                socket.close();
            } catch (IOException ignored) {
                // đã đóng
            }
        }
    }
}

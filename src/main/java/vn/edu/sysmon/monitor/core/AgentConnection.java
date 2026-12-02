package vn.edu.sysmon.monitor.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

import vn.edu.sysmon.config.Config;
import vn.edu.sysmon.protocol.Metric;
import vn.edu.sysmon.protocol.Protocol;

/**
 * Một kết nối tới một Agent Server, chạy trên một thread riêng.
 *
 * <p>Mỗi agent một kết nối TCP: monitor chủ động mở socket, gửi {@code HELLO <token>}
 * để bắt tay, rồi đọc bản tin theo từng dòng cho tới khi agent đóng kết nối. Một agent
 * lỗi không ảnh hưởng agent khác vì mỗi kết nối nằm trong thread của chính nó.
 */
public final class AgentConnection implements Runnable, AutoCloseable {

    private final Config.AgentEntry agent;
    private final Consumer<Metric> onMetric;

    /** Socket đang dùng, để {@link #close()} đóng được từ thread khác. */
    private volatile Socket socket;
    /** Đang chủ động dừng: lỗi đọc phát sinh do chính close() nên không cần báo. */
    private volatile boolean closing;

    public AgentConnection(Config.AgentEntry agent, Consumer<Metric> onMetric) {
        this.agent = agent;
        this.onMetric = onMetric;
    }

    @Override
    public void run() {
        String tag = "[" + agent.name() + " " + agent.host() + ":" + agent.port() + "]";
        boolean receivedAny = false;
        try (Socket active = new Socket()) {
            socket = active;
            // connect() có timeout: nếu agent đang tắt hoặc sai IP, hàm ném
            // SocketTimeoutException sau CONNECT_TIMEOUT_MS thay vì treo thread vô hạn.
            active.connect(new InetSocketAddress(agent.host(), agent.port()), Protocol.CONNECT_TIMEOUT_MS);
            // setSoTimeout: readLine() sẽ ném SocketTimeoutException nếu quá
            // READ_TIMEOUT_MS không nhận được dòng nào. Agent gửi 2 giây/lần nên
            // timeout này chỉ xảy ra khi agent đã chết.
            active.setSoTimeout(Protocol.READ_TIMEOUT_MS);
            active.setTcpNoDelay(true);
            System.out.println(tag + " đã kết nối TCP");

            PrintWriter out = new PrintWriter(
                    new OutputStreamWriter(active.getOutputStream(), StandardCharsets.UTF_8));
            // Bắt tay tầng ứng dụng ngay sau khi mở socket.
            String hello = agent.hasToken()
                    ? Protocol.HELLO_COMMAND + " " + agent.token()
                    : Protocol.HELLO_COMMAND;
            out.print(hello + "\n");
            out.flush();

            BufferedReader in = new BufferedReader(
                    new InputStreamReader(active.getInputStream(), StandardCharsets.UTF_8));
            String line;
            while ((line = in.readLine()) != null) {
                try {
                    Metric metric = Metric.fromJson(line);
                    receivedAny = true;
                    // In ra console để kiểm chứng khi chưa cần giao diện
                    System.out.println(tag + " " + metric);
                    onMetric.accept(metric);
                } catch (IllegalArgumentException e) {
                    // Một dòng hỏng không được làm chết cả kết nối
                    System.out.println(tag + " bản tin không hợp lệ: " + e.getMessage());
                }
            }
            if (!closing) {
                // Agent đóng ngay sau bắt tay gần như luôn là do token không khớp
                System.out.println(receivedAny
                        ? tag + " agent đóng kết nối"
                        : tag + " agent đóng kết nối trước bản tin đầu — kiểm tra token trong agents.txt");
            }
        } catch (SocketTimeoutException e) {
            if (!closing) {
                System.out.println(tag + " timeout sau " + Protocol.READ_TIMEOUT_MS
                        + " ms không nhận được bản tin — agent có thể đã chết");
            }
        } catch (IOException e) {
            if (!closing) {
                System.out.println(tag + " lỗi kết nối: " + e.getMessage());
            }
        } finally {
            socket = null;
        }

        // TODO(tv2): chuyển trạng thái CONNECTING -> ONLINE (nhận bản tin đầu) và
        // OFFLINE (quá READ_TIMEOUT_MS không có bản tin), thông báo cho MonitorManager
        // và giao diện; sau đó thử kết nối lại sau RECONNECT_DELAY_MS với backoff.
        // Giai đoạn khung chỉ chạy một lần: agent chết thì thread này kết thúc.
    }

    /**
     * Đóng socket của kết nối này.
     *
     * <p>Cần thiết vì thread đang chặn trong {@code readLine()} chỉ thoát khi socket bị
     * đóng; {@code Thread.interrupt()} và {@code Future.cancel(true)} không giải phóng
     * được lệnh đọc socket.
     */
    @Override
    public void close() {
        closing = true;
        Socket active = socket;
        if (active != null) {
            try {
                active.close();
            } catch (IOException ignored) {
                // socket đã đóng: không cần xử lý
            }
        }
    }
}

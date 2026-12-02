package vn.edu.sysmon.agent;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import vn.edu.sysmon.protocol.Protocol;

/**
 * Gửi heartbeat UDP định kỳ cho các monitor đang kết nối.
 *
 * <p>TCP dùng cho luồng chỉ số (phải đủ, đúng thứ tự), UDP dùng cho heartbeat: gói nhỏ,
 * gửi lặp lại, mất một gói không ảnh hưởng gì — đúng tinh thần của tầng vận chuyển UDP.
 */
public final class HeartbeatSender {

    private final String agentId;
    private final Supplier<List<InetAddress>> peers;
    private final ScheduledExecutorService scheduler;
    /** Một socket UDP dùng lại cho mọi gói; chỉ tạo khi thật sự có monitor để gửi. */
    private DatagramSocket socket;

    /**
     * @param agentId tên agent ghi trong gói heartbeat
     * @param peers   hàm trả về địa chỉ IP của các monitor đang kết nối
     */
    public HeartbeatSender(String agentId, Supplier<List<InetAddress>> peers) {
        this.agentId = agentId;
        this.peers = peers;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "agent-heartbeat");
            thread.setDaemon(true);
            return thread;
        });
    }

    public void start() {
        scheduler.scheduleAtFixedRate(this::sendOnce, 0L, Protocol.HEARTBEAT_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private synchronized void sendOnce() {
        List<InetAddress> targets = peers.get();
        if (targets.isEmpty()) {
            return;
        }
        String payload = "HEARTBEAT " + agentId + " " + System.currentTimeMillis() + "\n";
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        // UDP không có kết nối: mỗi lần gửi là một datagram độc lập, không báo lỗi khi mất gói
        try {
            if (socket == null) {
                socket = new DatagramSocket();
            }
            for (InetAddress address : targets) {
                socket.send(new DatagramPacket(data, data.length, address, Protocol.DEFAULT_HEARTBEAT_PORT));
            }
        } catch (IOException e) {
            System.out.println("[agent] không gửi được heartbeat UDP: " + e.getMessage());
        }
        // TODO(tv2): monitor chưa mở DatagramSocket lắng nghe cổng heartbeat (9009);
        // hiện tại gói UDP chỉ được gửi đi để minh chứng bằng Wireshark. Khi làm phần
        // timeout, monitor cần lắng nghe và dùng heartbeat để phát hiện agent còn sống.
    }

    /** Dừng gửi và đóng socket UDP (không đóng thì cổng tạm bị giữ tới khi tiến trình thoát). */
    public synchronized void stop() {
        scheduler.shutdownNow();
        if (socket != null) {
            socket.close();
            socket = null;
        }
    }
}

package network;

import audio.AudioManager;
import ui.P2PVoiceChatUI;

import java.io.*;
import java.net.*;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.*;

public class P2PNode {
    private static final String MULTICAST_GROUP = "230.0.0.1";
    private static final int MULTICAST_PORT = 8888;
    private static final int HEARTBEAT_TIMEOUT = 15000;

    private final String nickname;
    private final InetAddress localAddress;
    private final int tcpPort;
    private final int udpPort;

    private ServerSocket serverSocket;
    private DatagramSocket udpSocket;
    private volatile boolean running = false;

    private final ConcurrentHashMap<String, PeerInfo> discoveredPeers = new ConcurrentHashMap<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(4);

    private final P2PVoiceChatUI ui;

    private Socket callSocket;
    private PrintWriter callOut;
    private AudioManager audioManager;
    private PeerInfo activeCallPeer;

    public P2PNode(String nickname, InetAddress localAddress, int tcpPort, P2PVoiceChatUI ui) {
        this.nickname = nickname;
        this.localAddress = localAddress;
        this.tcpPort = tcpPort;
        this.udpPort = tcpPort + 1;
        this.ui = ui;
    }

    public String getNickname() { return nickname; }
    public int getUdpPort() { return udpPort; }

    public void start() {
        running = true;

        scheduler.execute(this::startTCPServer);

        scheduler.execute(this::listenForMulticastHellos);

        scheduler.scheduleAtFixedRate(this::sendHelloAnnouncement, 0, 3, TimeUnit.SECONDS);

        scheduler.scheduleAtFixedRate(this::removeInactivePeers, 5, 5, TimeUnit.SECONDS);

        System.out.println("Узел запущен. TCP: " + tcpPort + ", UDP: " + udpPort);
    }

    private void sendHelloAnnouncement() {
        try (DatagramSocket socket = new DatagramSocket()) {
            String message = "HELLO | " + nickname + " | " + localAddress.getHostAddress() + " | " + tcpPort;
            byte[] buf = message.getBytes();
            InetAddress group = InetAddress.getByName(MULTICAST_GROUP);
            DatagramPacket packet = new DatagramPacket(buf, buf.length, group, MULTICAST_PORT);
            socket.send(packet);
        } catch (IOException e) {
            System.err.println("Ошибка отправки HELLO: " + e.getMessage());
        }
    }

    private void listenForMulticastHellos() {
        try (MulticastSocket socket = new MulticastSocket(MULTICAST_PORT)) {
            InetAddress group = InetAddress.getByName(MULTICAST_GROUP);
            socket.joinGroup(new InetSocketAddress(group, MULTICAST_PORT), NetworkInterface.getByInetAddress(localAddress));
            socket.setSoTimeout(1000);

            byte[] buf = new byte[256];
            while (running) {
                try {
                    DatagramPacket packet = new DatagramPacket(buf, buf.length);
                    socket.receive(packet);
                    String received = new String(packet.getData(), 0, packet.getLength());
                    if (received.startsWith("HELLO")) {
                        parseHelloMessage(received);
                    }
                } catch (SocketTimeoutException ignored) {
                }
            }
            socket.leaveGroup(new InetSocketAddress(group, MULTICAST_PORT), NetworkInterface.getByInetAddress(localAddress));
        } catch (IOException e) {
            if (running) System.err.println("Multicast остановлен: " + e.getMessage());
        }
    }

    private void parseHelloMessage(String message) {
        String[] parts = message.split(" \\| ");
        if (parts.length == 4 && parts[0].equals("HELLO")) {
            String peerNick = parts[1];
            if (peerNick.equals(this.nickname)) return;

            try {
                InetAddress peerAddress = InetAddress.getByName(parts[2]);
                int peerPort = Integer.parseInt(parts[3]);
                PeerInfo peer = new PeerInfo(peerNick, peerAddress, peerPort);

                discoveredPeers.compute(peerNick, (key, oldValue) -> {
                    if (oldValue == null) {
                        System.out.println("Обнаружен: " + peer);
                        return peer;
                    } else {
                        oldValue.updateLastSeen();
                        return oldValue;
                    }
                });
                ui.updateUserList(new HashSet<>(discoveredPeers.values()));
            } catch (UnknownHostException e) {
                System.err.println("Неверный IP в HELLO: " + parts[2]);
            }
        }
    }

    private void removeInactivePeers() {
        long now = System.currentTimeMillis();
        boolean changed = discoveredPeers.entrySet().removeIf(entry -> {
            if (now - entry.getValue().getLastSeen() > HEARTBEAT_TIMEOUT) {
                System.out.println("Пир отключен: " + entry.getValue().getNickname());
                return true;
            }
            return false;
        });
        if (changed) ui.updateUserList(new HashSet<>(discoveredPeers.values()));
    }

    private void startTCPServer() {
        try {
            serverSocket = new ServerSocket(tcpPort);
            System.out.println("TCP-сервер слушает порт " + tcpPort);
            while (running) {
                Socket clientSocket = serverSocket.accept();
                scheduler.execute(() -> handleIncomingConnection(clientSocket));
            }
        } catch (IOException e) {
            if (running) System.err.println("Ошибка TCP-сервера: " + e.getMessage());
        }
    }

    private void handleIncomingConnection(Socket socket) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()));
             PrintWriter out = new PrintWriter(socket.getOutputStream(), true)) {

            String line;
            while ((line = in.readLine()) != null) {
                System.out.println("Входящая команда: " + line);

                if (line.startsWith("CALL_START")) {
                    String[] parts = line.split(" \\| ");
                    int callerUdpPort = Integer.parseInt(parts[1]);

                    out.println("CALL_ACCEPTED | " + udpPort);

                    this.callSocket = socket;
                    this.callOut = out;
                    startAudioStreams(socket.getInetAddress(), callerUdpPort);
                    ui.setStatusText("Разговор...");
                }
                else if (line.startsWith("CALL_END")) {
                    stopCall();
                    ui.setStatusText("Звонок завершён.");
                    break;
                }
                else if (line.startsWith("PING")) {
                    out.println("PONG");
                }
            }
        } catch (IOException e) {
            System.err.println("Входящее соединение потеряно: " + e.getMessage());
        } finally {
            stopCall();
        }
    }

    public void callPeer(PeerInfo peer) {
        try {
            Socket socket = new Socket(peer.getAddress(), peer.getTcpPort());
            PrintWriter out = new PrintWriter(socket.getOutputStream(), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream()));

            out.println("CALL_START | " + udpPort);

            String response = in.readLine();
            if (response != null && response.startsWith("CALL_ACCEPTED")) {
                String[] parts = response.split(" \\| ");
                int remoteUdpPort = Integer.parseInt(parts[1]);

                this.callSocket = socket;
                this.callOut = out;
                this.activeCallPeer = peer;

                startAudioStreams(peer.getAddress(), remoteUdpPort);
                ui.setStatusText("Разговор с " + peer.getNickname());

                scheduler.execute(() -> listenForCommands(in, socket));
            } else {
                socket.close();
                ui.setStatusText("Вызов отклонён.");
            }
        } catch (IOException e) {
            ui.setStatusText("Ошибка вызова: " + e.getMessage());
        }
    }

    private void listenForCommands(BufferedReader in, Socket socket) {
        try {
            String line;
            while ((line = in.readLine()) != null) {
                if (line.startsWith("CALL_END")) {
                    System.out.println("Собеседник завершил звонок.");
                    break;
                }
            }
        } catch (IOException e) {
            System.err.println("Соединение разорвано.");
        } finally {
            stopCall();
            ui.setStatusText("Звонок завершён.");
        }
    }

    public void endCall() {
        if (callOut != null && callSocket != null && !callSocket.isClosed()) {
            callOut.println("CALL_END");
        }
        stopCall();
        ui.setStatusText("Звонок завершён.");
    }

    private void startAudioStreams(InetAddress remoteAddress, int remoteUdpPort) {
        try {
            udpSocket = new DatagramSocket(udpPort);
            audioManager = new AudioManager(udpSocket);

            audioManager.startReceiving();
            audioManager.startSending(remoteAddress, remoteUdpPort);
        } catch (SocketException e) {
            System.err.println("Не удалось открыть UDP-сокет: " + e.getMessage());
        }
    }

    private void stopCall() {
        if (audioManager != null) {
            audioManager.stopAll();
            audioManager = null;
        }
        try {
            if (callSocket != null && !callSocket.isClosed()) {
                callSocket.close();
            }
        } catch (IOException ignored) {}
        callSocket = null;
        callOut = null;
        activeCallPeer = null;
    }

    public long sendPing(PeerInfo peer) {
        try (Socket pingSocket = new Socket()) {
            pingSocket.connect(new InetSocketAddress(peer.getAddress(), peer.getTcpPort()), 2000);

            PrintWriter out = new PrintWriter(pingSocket.getOutputStream(), true);
            BufferedReader in = new BufferedReader(new InputStreamReader(pingSocket.getInputStream()));

            long startTime = System.nanoTime();
            out.println("PING");
            String response = in.readLine();
            long endTime = System.nanoTime();

            if ("PONG".equals(response)) {
                return (endTime - startTime) / 1_000_000; // мс
            }
        } catch (SocketTimeoutException e) {
            System.err.println("Пинг: таймаут подключения.");
        } catch (IOException e) {
            System.err.println("Пинг: ошибка - " + e.getMessage());
        }
        return -1;
    }

    public PeerInfo getPeerByNickname(String nick) {
        return discoveredPeers.get(nick);
    }

    public boolean isInCall() {
        return callSocket != null && !callSocket.isClosed();
    }

    public void shutdown() {
        running = false;
        endCall();
        try { if (serverSocket != null) serverSocket.close(); } catch (IOException ignored) {}
        scheduler.shutdownNow();
        System.out.println("Узел остановлен.");
    }
}
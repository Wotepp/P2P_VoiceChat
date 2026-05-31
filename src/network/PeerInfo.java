package network;

import java.net.InetAddress;
import java.util.Objects;

public class PeerInfo {
    private final String nickname;
    private final InetAddress address;
    private final int tcpPort;
    private long lastSeen;

    public PeerInfo(String nickname, InetAddress address, int tcpPort) {
        this.nickname = nickname;
        this.address = address;
        this.tcpPort = tcpPort;
        this.lastSeen = System.currentTimeMillis();
    }

    public String getNickname() { return nickname; }
    public InetAddress getAddress() { return address; }
    public int getTcpPort() { return tcpPort; }
    public long getLastSeen() { return lastSeen; }
    public void updateLastSeen() { this.lastSeen = System.currentTimeMillis(); }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        PeerInfo peerInfo = (PeerInfo) o;
        return tcpPort == peerInfo.tcpPort &&
                nickname.equals(peerInfo.nickname) &&
                address.equals(peerInfo.address);
    }

    @Override
    public int hashCode() {
        return Objects.hash(nickname, address, tcpPort);
    }

    @Override
    public String toString() {
        return nickname + " (" + address.getHostAddress() + ":" + tcpPort + ")";
    }
}
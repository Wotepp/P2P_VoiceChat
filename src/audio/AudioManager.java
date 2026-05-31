package audio;

import javax.sound.sampled.*;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;

public class AudioManager {
    private static final AudioFormat AUDIO_FORMAT = new AudioFormat(
            8000.0f, 16, 1, true, false
    );

    private TargetDataLine microphone;
    private SourceDataLine speakers;

    private DatagramSocket udpSocket;
    private InetAddress remoteAddress;
    private int remoteUdpPort;

    private volatile boolean sendingAudio = false;
    private volatile boolean receivingAudio = false;

    private Thread sendThread;
    private Thread receiveThread;

    public AudioManager(DatagramSocket udpSocket) {
        this.udpSocket = udpSocket;
    }

    public void startSending(InetAddress remoteAddress, int remoteUdpPort) {
        this.remoteAddress = remoteAddress;
        this.remoteUdpPort = remoteUdpPort;
        sendingAudio = true;

        sendThread = new Thread(() -> {
            try {
                microphone = AudioSystem.getTargetDataLine(AUDIO_FORMAT);
                microphone.open(AUDIO_FORMAT);
                microphone.start();

                byte[] buffer = new byte[512];
                while (sendingAudio) {
                    int bytesRead = microphone.read(buffer, 0, buffer.length);
                    if (bytesRead > 0) {
                        DatagramPacket packet = new DatagramPacket(
                                buffer, bytesRead, remoteAddress, remoteUdpPort
                        );
                        udpSocket.send(packet);
                    }
                }
            } catch (LineUnavailableException | IOException e) {
                System.err.println("Ошибка отправки аудио: " + e.getMessage());
            } finally {
                if (microphone != null) {
                    microphone.close();
                }
            }
        });
        sendThread.setDaemon(true);
        sendThread.start();
    }

    public void stopSending() {
        sendingAudio = false;
        if (sendThread != null) {
            sendThread.interrupt();
        }
        if (microphone != null && microphone.isOpen()) {
            microphone.close();
        }
    }

    public void startReceiving() {
        receivingAudio = true;
        receiveThread = new Thread(() -> {
            try {
                speakers = AudioSystem.getSourceDataLine(AUDIO_FORMAT);
                speakers.open(AUDIO_FORMAT);
                speakers.start();

                byte[] buffer = new byte[512];
                while (receivingAudio) {
                    DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                    udpSocket.receive(packet);

                    if (sendingAudio || !udpSocket.isClosed()) {
                        speakers.write(packet.getData(), 0, packet.getLength());
                    }
                }
            } catch (LineUnavailableException | IOException e) {
                if (receivingAudio) {
                    System.err.println("Ошибка приёма аудио: " + e.getMessage());
                }
            } finally {
                if (speakers != null) {
                    speakers.drain();
                    speakers.close();
                }
            }
        });
        receiveThread.setDaemon(true);
        receiveThread.start();
    }

    public void stopReceiving() {
        receivingAudio = false;
        if (udpSocket != null && !udpSocket.isClosed()) {
            udpSocket.close();
        }
        if (receiveThread != null) {
            receiveThread.interrupt();
        }
        if (speakers != null && speakers.isOpen()) {
            speakers.close();
        }
    }

    public void stopAll() {
        stopSending();
        stopReceiving();
    }
}
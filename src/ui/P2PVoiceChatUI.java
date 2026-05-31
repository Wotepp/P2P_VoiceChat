package ui;

import network.P2PNode;
import network.PeerInfo;

import javax.swing.*;
import java.awt.*;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Set;

public class P2PVoiceChatUI extends JFrame {
    private JTextField nicknameField;
    private JTextField portField;
    private JButton startStopButton;

    private DefaultListModel<String> onlineUsersModel;
    private JList<String> onlineUsersList;

    private JButton callButton;
    private JButton endCallButton;

    private JButton pingButton;
    private JLabel pingResultLabel;

    private JLabel statusLabel;

    private P2PNode p2pNode;
    private boolean isNodeRunning = false;

    public P2PVoiceChatUI() {
        super("P2P Голосовой Чат + Пинг");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(500, 450);
        setLayout(new BorderLayout(10, 10));

        JPanel topPanel = new JPanel(new GridLayout(3, 2, 5, 5));
        topPanel.setBorder(BorderFactory.createTitledBorder("Настройки узла"));
        topPanel.add(new JLabel("Ник:"));
        nicknameField = new JTextField(System.getProperty("user.name", "User"));
        topPanel.add(nicknameField);
        topPanel.add(new JLabel("Порт (TCP):"));
        portField = new JTextField("5000");
        topPanel.add(portField);
        startStopButton = new JButton("Запустить ожидание");
        topPanel.add(startStopButton);
        statusLabel = new JLabel("Статус: Не запущен");
        topPanel.add(statusLabel);
        add(topPanel, BorderLayout.NORTH);

        JPanel centerPanel = new JPanel(new BorderLayout(5, 5));
        centerPanel.setBorder(BorderFactory.createTitledBorder("Доступные для звонка"));
        onlineUsersModel = new DefaultListModel<>();
        onlineUsersList = new JList<>(onlineUsersModel);
        onlineUsersList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        centerPanel.add(new JScrollPane(onlineUsersList), BorderLayout.CENTER);
        add(centerPanel, BorderLayout.CENTER);

        JPanel bottomPanel = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 5));
        callButton = new JButton("Позвонить");
        endCallButton = new JButton("Завершить");
        pingButton = new JButton("Проверить связь");
        pingResultLabel = new JLabel("Пинг: -");

        callButton.setEnabled(false);
        endCallButton.setEnabled(false);
        pingButton.setEnabled(false);

        bottomPanel.add(callButton);
        bottomPanel.add(endCallButton);
        bottomPanel.add(pingButton);
        bottomPanel.add(pingResultLabel);
        add(bottomPanel, BorderLayout.SOUTH);

        addListeners();
    }

    private void addListeners() {
        startStopButton.addActionListener(e -> {
            if (!isNodeRunning) startNode();
            else stopNode();
        });

        callButton.addActionListener(e -> {
            String selectedNick = onlineUsersList.getSelectedValue();
            if (selectedNick != null && p2pNode != null) {
                PeerInfo peer = p2pNode.getPeerByNickname(selectedNick);
                if (peer != null) {
                    p2pNode.callPeer(peer);
                    endCallButton.setEnabled(true);
                    callButton.setEnabled(false);
                }
            }
        });

        endCallButton.addActionListener(e -> {
            if (p2pNode != null) {
                p2pNode.endCall();
                endCallButton.setEnabled(false);
                callButton.setEnabled(true);
            }
        });

        pingButton.addActionListener(e -> {
            String selectedNick = onlineUsersList.getSelectedValue();
            if (selectedNick != null && p2pNode != null) {
                PeerInfo peer = p2pNode.getPeerByNickname(selectedNick);
                if (peer != null) {
                    long pingMs = p2pNode.sendPing(peer);
                    if (pingMs >= 0) {
                        pingResultLabel.setText("Пинг: " + pingMs + " мс");
                    } else {
                        pingResultLabel.setText("Пинг: тайм-аут / ошибка");
                    }
                }
            }
        });

        onlineUsersList.addListSelectionListener(e -> {
            boolean selected = !onlineUsersList.isSelectionEmpty();
            callButton.setEnabled(selected && p2pNode != null && !p2pNode.isInCall());
            pingButton.setEnabled(selected && p2pNode != null);
        });
    }

    private void startNode() {
        try {
            String nick = nicknameField.getText();
            int port = Integer.parseInt(portField.getText());
            InetAddress localIP = InetAddress.getLocalHost();

            p2pNode = new P2PNode(nick, localIP, port, this);
            new Thread(p2pNode::start).start();

            isNodeRunning = true;
            startStopButton.setText("Остановить");
            statusLabel.setText("Статус: Онлайн");
            nicknameField.setEnabled(false);
            portField.setEnabled(false);
            pingButton.setEnabled(true);

        } catch (UnknownHostException ex) {
            JOptionPane.showMessageDialog(this, "Не удалось определить IP.", "Ошибка", JOptionPane.ERROR_MESSAGE);
        } catch (NumberFormatException ex) {
            JOptionPane.showMessageDialog(this, "Некорректный порт.", "Ошибка", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void stopNode() {
        if (p2pNode != null) p2pNode.shutdown();
        isNodeRunning = false;
        startStopButton.setText("Запустить ожидание");
        statusLabel.setText("Статус: Не запущен");
        nicknameField.setEnabled(true);
        portField.setEnabled(true);
        callButton.setEnabled(false);
        endCallButton.setEnabled(false);
        pingButton.setEnabled(false);
        onlineUsersModel.clear();
    }

    public void updateUserList(Set<PeerInfo> peers) {
        SwingUtilities.invokeLater(() -> {
            onlineUsersModel.clear();
            for (PeerInfo peer : peers) {
                if (!peer.getNickname().equals(p2pNode.getNickname())) {
                    onlineUsersModel.addElement(peer.getNickname());
                }
            }
        });
    }

    public void setStatusText(String text) {
        SwingUtilities.invokeLater(() -> statusLabel.setText("Статус: " + text));
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> new P2PVoiceChatUI().setVisible(true));
    }
}
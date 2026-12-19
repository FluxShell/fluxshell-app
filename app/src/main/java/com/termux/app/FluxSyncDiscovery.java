package com.termux.app;

import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** UDP 47820 LAN discovery matching FluxShell Desktop. */
final class FluxSyncDiscovery {
    static final String MAGIC = "FLUXSHELL_DISCOVER_V1";
    static final int DEFAULT_PORT = 47820;
    private FluxSyncDiscovery() {}

    static String discoverRequest(String deviceId, String deviceName, int syncPort) {
        return "{\"magic\":" + FluxSyncJson.quote(MAGIC) +
            ",\"type\":\"discover\",\"deviceId\":" + FluxSyncJson.quote(deviceId) +
            ",\"deviceName\":" + FluxSyncJson.quote(deviceName) +
            ",\"syncPort\":" + syncPort + "}";
    }

    static String discoverResponse(String deviceId, String deviceName, int syncPort) {
        return "{\"magic\":" + FluxSyncJson.quote(MAGIC) +
            ",\"type\":\"response\",\"deviceId\":" + FluxSyncJson.quote(deviceId) +
            ",\"deviceName\":" + FluxSyncJson.quote(deviceName) +
            ",\"syncPort\":" + syncPort + "}";
    }

    static List<FluxSyncDiscoveredDevice> discover(String ownDeviceId, String ownName, int ownSyncPort, int timeoutMs) {
        return discover(ownDeviceId, ownName, ownSyncPort, DEFAULT_PORT, timeoutMs);
    }

    static List<FluxSyncDiscoveredDevice> discover(String ownDeviceId, String ownName, int ownSyncPort, int discoveryPort, int timeoutMs) {
        Map<String, FluxSyncDiscoveredDevice> found = new LinkedHashMap<>();
        DatagramSocket socket = null;
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
            byte[] request = discoverRequest(ownDeviceId, ownName, ownSyncPort).getBytes(StandardCharsets.UTF_8);
            try { socket.send(new DatagramPacket(request, request.length, new InetSocketAddress(InetAddress.getByName("255.255.255.255"), discoveryPort))); }
            catch (Exception ignored) {}
            try { socket.send(new DatagramPacket(request, request.length, new InetSocketAddress(InetAddress.getLoopbackAddress(), discoveryPort))); }
            catch (Exception ignored) {}
            socket.setSoTimeout(250);
            long deadline = System.currentTimeMillis() + Math.max(300, timeoutMs);
            byte[] buffer = new byte[8192];
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                } catch (SocketTimeoutException timeout) {
                    continue;
                } catch (SocketException closed) {
                    break;
                }
                try {
                    String text = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                    Map<String, Object> map = FluxSyncJson.parseObject(text);
                    if (!MAGIC.equals(FluxSyncJson.string(map.get("magic"), ""))) continue;
                    if (!"response".equals(FluxSyncJson.string(map.get("type"), ""))) continue;
                    String id = FluxSyncJson.string(map.get("deviceId"), "");
                    if (id.isEmpty() || id.equals(ownDeviceId)) continue;
                    String name = FluxSyncJson.string(map.get("deviceName"), "FluxShell device");
                    int port = FluxSyncJson.intValue(map.get("syncPort"), 0);
                    if (port < 1 || port > 65535) continue;
                    String host = packet.getAddress().getHostAddress();
                    found.put(id, new FluxSyncDiscoveredDevice(id, name, host, port));
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {
        } finally {
            if (socket != null) {
                try { socket.close(); } catch (Exception ignored) {}
            }
        }
        List<FluxSyncDiscoveredDevice> list = new ArrayList<>(found.values());
        Collections.sort(list, (a, b) -> String.CASE_INSENSITIVE_ORDER.compare(a.name == null ? "" : a.name, b.name == null ? "" : b.name));
        return list;
    }

    static final class Responder implements AutoCloseable {
        private final DatagramSocket socket;
        private final String deviceId, deviceName;
        private final int syncPort;
        private final Thread thread;
        private volatile boolean running = true;

        Responder(String deviceId, String deviceName, int syncPort, int discoveryPort) throws Exception {
            this.deviceId = deviceId;
            this.deviceName = deviceName;
            this.syncPort = syncPort;
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(discoveryPort));
            thread = new Thread(this::loop, "FluxSyncDiscovery");
            thread.setDaemon(true);
            thread.start();
        }

        private void loop() {
            byte[] buffer = new byte[8192];
            while (running) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                    String text = new String(packet.getData(), packet.getOffset(), packet.getLength(), StandardCharsets.UTF_8);
                    Map<String, Object> map = FluxSyncJson.parseObject(text);
                    if (!MAGIC.equals(FluxSyncJson.string(map.get("magic"), ""))) continue;
                    if (!"discover".equals(FluxSyncJson.string(map.get("type"), ""))) continue;
                    String id = FluxSyncJson.string(map.get("deviceId"), "");
                    if (id.equals(deviceId)) continue;
                    byte[] response = discoverResponse(deviceId, deviceName, syncPort).getBytes(StandardCharsets.UTF_8);
                    socket.send(new DatagramPacket(response, response.length, packet.getAddress(), packet.getPort()));
                } catch (SocketException e) {
                    if (running) continue;
                    break;
                } catch (Exception ignored) {}
            }
        }

        @Override public void close() {
            running = false;
            try { socket.close(); } catch (Exception ignored) {}
        }
    }
}

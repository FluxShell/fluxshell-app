package com.termux.app;
import com.jcraft.jsch.ChannelExec;
import com.jcraft.jsch.Session;
import java.io.*;
final class FluxCodexSsh {
    static final String COMMAND = "exec /bin/bash -lc 'exec codex app-server --listen stdio://'";
    private FluxCodexSsh() {}
    static FluxCodexTransport open(Session session, Closeable owner, int timeout) throws Exception {
        ChannelExec channel = null;
        boolean success = false;
        try {
            if (session == null || !session.isConnected() || timeout < 3 || timeout > 60) throw new IOException("SSH connection unavailable");
            channel = (ChannelExec) session.openChannel("exec");
            channel.setPty(false);
            channel.setAgentForwarding(false);
            channel.setXForwarding(false);
            channel.setCommand(COMMAND);
            channel.setErrStream(new OutputStream() { public void write(int value) {} public void write(byte[] data,int offset,int size) {} });
            InputStream in = channel.getInputStream();
            OutputStream out = channel.getOutputStream();
            channel.connect(timeout * 1000);
            final ChannelExec active = channel;
            FluxCodexTransport transport = new FluxCodexTransport(in, out, () -> { try { active.disconnect(); } finally { owner.close(); } });
            success = true;
            return transport;
        } finally {
            if (!success) { try { if (channel != null) channel.disconnect(); } finally { owner.close(); } }
        }
    }
}

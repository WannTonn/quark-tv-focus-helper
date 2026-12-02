package local.quark.focushelper;

import android.content.Context;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.security.cert.*;
import java.security.spec.PKCS8EncodedKeySpec;
import javax.net.ssl.*;

/** ADB over TLS, restricted to this device's loopback listener. */
final class LocalAdb implements Closeable {
    private Socket socket;
    private InputStream input;
    private OutputStream output;
    private static int code(String s) {
        return s.charAt(0) | s.charAt(1) << 8 | s.charAt(2) << 16 | s.charAt(3) << 24;
    }
    private static final int CNXN = code("CNXN"), STLS = code("STLS"), OPEN = code("OPEN"),
        OKAY = code("OKAY"), WRTE = code("WRTE"), CLSE = code("CLSE");
    LocalAdb(Context context, int port) throws Exception {
        try {
            socket = new Socket();
            socket.connect(new InetSocketAddress("127.0.0.1", port), 1500);
            socket.setSoTimeout(3000);
            input = socket.getInputStream(); output = socket.getOutputStream();
            send(CNXN, 0x01000001, 1024 * 1024, "host::\0".getBytes(StandardCharsets.UTF_8));
            if (read().command != STLS) throw new IOException("Wireless TLS required");
            send(STLS, 0x01000000, 0, new byte[0]);
            android.content.SharedPreferences prefs = context.getSharedPreferences("recovery", 0);
            byte[] key = Base64.decode(prefs.getString("adb_key", ""), Base64.DEFAULT);
            byte[] cert = Base64.decode(prefs.getString("adb_cert", ""), Base64.DEFAULT);
            final PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(key));
            final X509Certificate certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(cert));
            // adbd's issuer hints are public-key fingerprints, not normal certificate CAs.
            KeyManager[] keys = { new X509ExtendedKeyManager() {
                public String chooseClientAlias(String[] t, Principal[] i, Socket s) { return "adb"; }
                public String chooseEngineClientAlias(String[] t, Principal[] i, SSLEngine e) { return "adb"; }
                public String[] getClientAliases(String t, Principal[] i) { return new String[] {"adb"}; }
                public X509Certificate[] getCertificateChain(String a) { return new X509Certificate[] {certificate}; }
                public PrivateKey getPrivateKey(String a) { return privateKey; }
                public String chooseServerAlias(String t, Principal[] i, Socket s) { return null; }
                public String[] getServerAliases(String t, Principal[] i) { return null; }
            }};
            // adbd has a self-signed certificate; this transport never leaves loopback.
            TrustManager[] trust = { new X509TrustManager() {
                public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                public void checkClientTrusted(X509Certificate[] c, String a) { }
                public void checkServerTrusted(X509Certificate[] c, String a) { }
            }};
            SSLContext tls = SSLContext.getInstance("TLSv1.3");
            tls.init(keys, trust, new SecureRandom());
            SSLSocket secure = (SSLSocket) tls.getSocketFactory().createSocket(socket, "127.0.0.1", port, true);
            socket = secure; secure.setSoTimeout(3000); secure.startHandshake();
            input = secure.getInputStream(); output = secure.getOutputStream();
            if (read().command != CNXN) throw new IOException("ADB identity not paired");
        } catch (Exception e) { close(); throw e; }
    }
    String shell(String command) throws Exception {
        // Legacy shell: uses a PTY and can hang up a newly detached child on close.
        send(OPEN, 1, 0, ("exec:" + command + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        for (;;) {
            Packet packet = read();
            if (packet.command == WRTE) {
                if (result.size() + packet.data.length > 65536) throw new IOException("Output too large");
                result.write(packet.data); send(OKAY, 1, packet.arg0, new byte[0]);
            } else if (packet.command == CLSE) {
                send(CLSE, 1, packet.arg0, new byte[0]);
                return new String(result.toByteArray(), StandardCharsets.UTF_8);
            } else if (packet.command != OKAY) throw new IOException("Unexpected ADB packet");
        }
    }
    private void send(int command, int arg0, int arg1, byte[] data) throws IOException {
        int checksum = 0; for (byte b : data) checksum += b & 255;
        output.write(ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command).putInt(arg0).putInt(arg1).putInt(data.length)
            .putInt(checksum).putInt(command ^ -1).array());
        output.write(data); output.flush();
    }
    private Packet read() throws IOException {
        ByteBuffer header = ByteBuffer.wrap(exact(24)).order(ByteOrder.LITTLE_ENDIAN);
        Packet packet = new Packet();
        packet.command = header.getInt(); packet.arg0 = header.getInt(); header.getInt();
        int length = header.getInt(); header.getInt();
        if (header.getInt() != (packet.command ^ -1) || length < 0 || length > 1024 * 1024)
            throw new IOException("Invalid ADB packet");
        packet.data = exact(length); return packet;
    }
    private byte[] exact(int size) throws IOException {
        byte[] data = new byte[size]; int offset = 0;
        while (offset < size) {
            int count = input.read(data, offset, size - offset);
            if (count < 0) throw new EOFException(); offset += count;
        }
        return data;
    }
    private static final class Packet { int command, arg0; byte[] data; }
    @Override public void close() { if (socket != null) try { socket.close(); } catch (IOException ignored) { } }
}

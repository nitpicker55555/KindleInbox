package fun.puzhen.papershare;

import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.*;
import org.json.JSONObject;
import static java.nio.charset.StandardCharsets.*;

/** The receiver authenticates the Pad certificate, then proves possession of its pairing key. */
final class LocalSender {
    private final SSLServerSocketFactory factory;
    private final Mac mac = Mac.getInstance("HmacSHA256");

    LocalSender(JSONObject config) throws Exception {
        byte[] der = Base64.decode(config.getString("privateKey"), Base64.DEFAULT);
        PrivateKey key = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
        byte[] pem = config.getString("certificate").getBytes(US_ASCII);
        Certificate cert = CertificateFactory.getInstance("X.509").generateCertificate(new ByteArrayInputStream(pem));
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null);
        store.setKeyEntry("sender", key, new char[0], new Certificate[]{cert});
        KeyManagerFactory managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        managers.init(store, new char[0]);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(managers.getKeyManagers(), null, null);
        factory = ssl.getServerSocketFactory();
        mac.init(new SecretKeySpec(config.getString("sender").getBytes(UTF_8), "HmacSHA256"));
        mac.init(new SecretKeySpec(mac.doFinal("KindlePush local v1".getBytes(US_ASCII)), "HmacSHA256"));
    }

    private String sign(String message) {
        return SharedDocument.hex(mac.doFinal(message.getBytes(US_ASCII)));
    }

    private List<InetAddress> broadcasts() throws IOException {
        List<InetAddress> targets = new ArrayList<>();
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (network.isLoopback() || !network.isUp() || network.isPointToPoint()) continue;
            for (InterfaceAddress item : network.getInterfaceAddresses()) {
                if (item.getBroadcast() != null && item.getAddress().isSiteLocalAddress()) targets.add(item.getBroadcast());
            }
        }
        return targets;
    }

    boolean send(SharedDocument doc, JSONObject meta, Share screen) throws Exception {
        List<InetAddress> targets = broadcasts();
        if (targets.isEmpty()) return false;
        try (SSLServerSocket server = (SSLServerSocket) factory.createServerSocket(0);
             DatagramSocket udp = new DatagramSocket()) {
            server.setEnabledProtocols(new String[]{"TLSv1.2"});
            udp.setBroadcast(true);
            String challenge = "KP1 " + server.getLocalPort() + " " + UUID.randomUUID().toString().replace("-", "");
            byte[] offer = (challenge + " " + sign(challenge)).getBytes(US_ASCII);
            byte[] expected = sign("receive " + challenge).getBytes(US_ASCII);
            for (int wait : new int[]{350, 650}) {
                for (InetAddress target : targets) {
                    try { udp.send(new DatagramPacket(offer, offer.length, target, 18644)); }
                    catch (IOException unavailable) { /* Try the next active network. */ }
                }
                server.setSoTimeout(wait);
                SSLSocket peer;
                try { peer = (SSLSocket) server.accept(); }
                catch (SocketTimeoutException timeout) { continue; }
                try (SSLSocket socket = peer) {
                    if (!socket.getInetAddress().isSiteLocalAddress()) continue;
                    socket.setSoTimeout(4000);
                    socket.setTcpNoDelay(true);
                    socket.startHandshake();
                    InputStream input = new BufferedInputStream(socket.getInputStream());
                    if (!MessageDigest.isEqual(expected, line(input).getBytes(US_ASCII))) continue;
                    socket.setSoTimeout(20000);
                    OutputStream output = socket.getOutputStream();
                    output.write((meta.toString() + "\n").getBytes(UTF_8));
                    String state = line(input);
                    if (state.equals("ready")) transfer(doc, screen, input, output);
                    else if (!state.equals("exists")) throw new IOException("invalid acceptance");
                    socket.setSoTimeout(90000);
                    if (!line(input).equals("saved " + doc.id)) throw new IOException("receipt mismatch");
                    screen.progress(screen.getString(R.string.lan_send), 100, 100);
                    return true;
                }
            }
        }
        return false;
    }

    private void transfer(SharedDocument doc, Share screen, InputStream input, OutputStream output) throws IOException {
        try (DataInputStream in = new DataInputStream(new FileInputStream(doc.file))) {
            long size = doc.file.length(), sent = 0;
            byte[] block = new byte[256 * 1024];
            while (sent < size) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                int count = (int) Math.min(size - sent, block.length);
                in.readFully(block, 0, count);
                output.write(block, 0, count);
                long previous = sent;
                sent += count;
                int up = Share.percent(sent, size);
                screen.progress(screen.getString(R.string.lan_send), up, Share.percent(previous, size));
                if (!line(input).equals(Long.toString(sent))) throw new IOException("offset mismatch");
                screen.progress(screen.getString(R.string.lan_send), up, up);
            }
        }
    }

    private String line(InputStream in) throws IOException {
        StringBuilder text = new StringBuilder();
        while (text.length() < 256) {
            int value = in.read();
            if (value == -1) throw new EOFException();
            if (value == '\n') return text.toString();
            text.append((char) value);
        }
        throw new IOException("invalid reply");
    }
}

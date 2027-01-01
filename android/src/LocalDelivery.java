package fun.puzhen.paperinbox;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.CertificateFactory;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.*;
import org.json.JSONObject;

/** Receive signed offers from paired senders while awake. */
final class LocalDelivery extends Thread {
    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile DatagramSocket listener;
    private final Mac mac;
    private final SSLSocketFactory tls;
    private String previous;

    LocalDelivery(Context context) throws Exception {
        super("Kindle local inbox");
        this.context = context.getApplicationContext();
        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null);
        JSONObject profile = fun.puzhen.paper.Pairing.current(context);
        for (String sender : new String[]{"lan", "android"}) {
            byte[] pem = profile.getString(sender).getBytes(StandardCharsets.US_ASCII);
            trust.setCertificateEntry(sender, CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(pem)));
        }
        TrustManagerFactory managers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        managers.init(trust);
        SSLContext ssl = SSLContext.getInstance("TLS");
        ssl.init(null, managers.getTrustManagers(), null);
        tls = ssl.getSocketFactory();
        byte[] key = android.util.Base64.decode(profile.getString("key"), android.util.Base64.DEFAULT);
        mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
    }

    void shutdown() {
        interrupt();
        DatagramSocket socket = listener;
        if (socket != null) socket.close();
    }

    @Override public void run() {
        WifiManager wifi = context.getSystemService(WifiManager.class);
        WifiManager.MulticastLock lock = wifi == null ? null : wifi.createMulticastLock("Kindle local inbox");
        try (DatagramSocket socket = new DatagramSocket(18644)) {
            listener = socket;
            if (lock != null) {
                try {
                    lock.acquire();
                } catch (SecurityException unavailable) {
                    // Some VeraDroid builds expose the network as Ethernet.
                }
            }
            byte[] buffer = new byte[256];
            while (!isInterrupted()) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                try {
                    accept(packet);
                } catch (Exception unavailable) {
                    // The sender retries through the queue, using the same ID.
                }
            }
        } catch (IOException | SecurityException unavailable) {
            // Queue delivery runs independently of local network access.
        } finally {
            if (lock != null && lock.isHeld()) lock.release();
        }
    }

    private String sign(String value) {
        return Delivery.hex(mac.doFinal(value.getBytes(StandardCharsets.US_ASCII)));
    }

    private void accept(DatagramPacket packet) throws Exception {
        InetAddress sender = packet.getAddress();
        if (!sender.isSiteLocalAddress() && !sender.isLinkLocalAddress()) return;
        String offer = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.US_ASCII);
        if (offer.equals(previous) || !offer.matches("KP1 [0-9]{1,5} [a-f0-9]{32} [a-f0-9]{64}")) return;
        String challenge = offer.substring(0, offer.lastIndexOf(' '));
        String[] fields = offer.split(" ");
        if (!MessageDigest.isEqual(sign(challenge).getBytes(StandardCharsets.US_ASCII),
                                   fields[3].getBytes(StandardCharsets.US_ASCII))) return;
        previous = offer;
        if (!context.getSystemService(PowerManager.class).isInteractive() || Delivery.needsStorage(context)) return;
        int port = Integer.parseInt(fields[1]);
        try (SSLSocket socket = (SSLSocket) tls.createSocket()) {
            socket.connect(new InetSocketAddress(sender, port), 2000);
            socket.setSoTimeout(10000);
            socket.setTcpNoDelay(true);
            socket.startHandshake();
            DataOutputStream reply = new DataOutputStream(socket.getOutputStream());
            reply.writeBytes(sign("receive " + challenge) + "\n");
            InputStream stream = new BufferedInputStream(socket.getInputStream());
            JSONObject row = readHeader(stream);
            row.put("auto", row.getBoolean("auto") ? 1 : 0);
            row.put("transport", "lan");
            synchronized (SyncJob.class) {
                try {
                    new Delivery(context).receive(row, stream, reply);
                } finally {
                    DownloadProgress.update(null, 0);
                    main.post(() -> SyncJob.openPending(context));
                }
            }
        }
    }

    private JSONObject readHeader(InputStream stream) throws Exception {
        ByteArrayOutputStream line = new ByteArrayOutputStream();
        while (line.size() < 4096) {
            int value = stream.read();
            if (value < 0) throw new EOFException();
            if (value == '\n') return new JSONObject(line.toString("UTF-8"));
            line.write(value);
        }
        throw new IOException(context.getString(R.string.long_header));
    }
}

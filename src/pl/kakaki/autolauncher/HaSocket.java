package pl.kakaki.autolauncher;

import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.SecureRandom;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Minimalny klient WebSocket API Home Assistant: łączy się, loguje tokenem, wysyła jedno
 * polecenie i zwraca wynik. Używany do kopii ustawień w danych użytkownika HA
 * (frontend/set_user_data), których nie ma w REST API.
 */
final class HaSocket {
    private HaSocket() {
    }

    /** Wynik polecenia (pole „result”); SecurityException przy złym tokenie. */
    static Object call(String base, String token, JSONObject msg, int timeout) throws Exception {
        URL u = new URL(base);
        boolean tls = u.getProtocol().equalsIgnoreCase("https");
        String host = u.getHost();
        int port = u.getPort() > 0 ? u.getPort() : (tls ? 443 : 80);
        Socket s = new Socket();
        s.connect(new InetSocketAddress(host, port), timeout);
        s.setSoTimeout(Math.max(timeout, 10000));
        if (tls) {
            SSLSocket ss = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault()).createSocket(s, host, port, true);
            ss.startHandshake();
            // gniazdo TLS nie sprawdza nazwy serwera samo — robimy to jak HttpsURLConnection
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, ss.getSession())) {
                ss.close();
                throw new SSLException("hostname");
            }
            s = ss;
        }
        try {
            InputStream in = new BufferedInputStream(s.getInputStream());
            OutputStream out = s.getOutputStream();
            byte[] key = new byte[16];
            new SecureRandom().nextBytes(key);
            String path = u.getPath() == null ? "" : u.getPath();
            while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
            out.write(("GET " + path + "/api/websocket HTTP/1.1\r\n"
                    + "Host: " + host + (u.getPort() > 0 ? ":" + port : "") + "\r\n"
                    + "Upgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Key: " + Base64.encodeToString(key, Base64.NO_WRAP) + "\r\n"
                    + "Sec-WebSocket-Version: 13\r\n\r\n").getBytes("UTF-8"));
            out.flush();
            String status = line(in);
            if (!status.contains(" 101")) throw new Exception(status);
            while (!line(in).isEmpty()) {
                // nagłówki odpowiedzi — niepotrzebne
            }
            read(in, out); // auth_required
            send(out, new JSONObject().put("type", "auth").put("access_token", token).toString());
            JSONObject m = new JSONObject(read(in, out));
            if (!"auth_ok".equals(m.optString("type"))) throw new SecurityException("token");
            JSONObject req = new JSONObject(msg.toString()).put("id", 1);
            send(out, req.toString());
            while (true) {
                m = new JSONObject(read(in, out));
                if (m.optInt("id") != 1 || !"result".equals(m.optString("type"))) continue;
                if (!m.optBoolean("success")) {
                    JSONObject err = m.optJSONObject("error");
                    throw new Exception(err != null ? err.optString("message") : "error");
                }
                return m.opt("result");
            }
        } finally {
            s.close();
        }
    }

    private static int b(InputStream in) throws Exception {
        int v = in.read();
        if (v < 0) throw new EOFException();
        return v;
    }

    private static String line(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        int c;
        while ((c = b(in)) != '\n') if (c != '\r') bo.write(c);
        return bo.toString("UTF-8");
    }

    /** Jedna pełna wiadomość tekstowa (składa fragmenty, odpowiada na ping). */
    private static String read(InputStream in, OutputStream out) throws Exception {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        while (true) {
            int b0 = b(in), b1 = b(in);
            int op = b0 & 0x0F;
            long len = b1 & 0x7F;
            if (len == 126) len = (b(in) << 8) | b(in);
            else if (len == 127) {
                len = 0;
                for (int i = 0; i < 8; i++) len = (len << 8) | b(in);
            }
            byte[] mask = null;
            if ((b1 & 0x80) != 0) mask = new byte[]{(byte) b(in), (byte) b(in), (byte) b(in), (byte) b(in)};
            if (len > 16 * 1024 * 1024) throw new Exception("frame too large");
            byte[] p = new byte[(int) len];
            int off = 0;
            while (off < p.length) {
                int n = in.read(p, off, p.length - off);
                if (n < 0) throw new EOFException();
                off += n;
            }
            if (mask != null) for (int i = 0; i < p.length; i++) p[i] ^= mask[i % 4];
            if (op == 8) throw new EOFException("closed");
            if (op == 9) {
                frame(out, 0xA, p);
                continue;
            }
            if (op != 0 && op != 1) continue; // pong / binarne — pomijamy
            msg.write(p);
            if ((b0 & 0x80) != 0) return msg.toString("UTF-8");
        }
    }

    private static void send(OutputStream out, String text) throws Exception {
        frame(out, 1, text.getBytes("UTF-8"));
    }

    private static void frame(OutputStream out, int op, byte[] p) throws Exception {
        ByteArrayOutputStream f = new ByteArrayOutputStream();
        f.write(0x80 | op);
        if (p.length < 126) f.write(0x80 | p.length);
        else if (p.length < 65536) {
            f.write(0x80 | 126);
            f.write(p.length >> 8);
            f.write(p.length & 0xFF);
        } else {
            f.write(0x80 | 127);
            for (int i = 7; i >= 0; i--) f.write((int) (((long) p.length >> (8 * i)) & 0xFF));
        }
        byte[] mask = new byte[4];
        new SecureRandom().nextBytes(mask);
        f.write(mask);
        for (int i = 0; i < p.length; i++) f.write(p[i] ^ mask[i % 4]);
        out.write(f.toByteArray());
        out.flush();
    }
}

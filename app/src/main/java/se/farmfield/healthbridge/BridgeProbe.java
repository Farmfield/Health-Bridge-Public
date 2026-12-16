package se.farmfield.healthbridge;

import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** A real, read-only HTTP check; a notification or live process is not enough. */
final class BridgeProbe {
    static String read(int port, String token) throws Exception {
        var connection = (HttpURLConnection) new URL("http://127.0.0.1:" + port + "/health").openConnection();
        connection.setConnectTimeout(2000);
        connection.setReadTimeout(2000);
        connection.setRequestProperty("Authorization", "Bearer " + token);
        try {
            if (connection.getResponseCode() != 200) throw new IllegalStateException("Receiver not ready");
            try (var input = connection.getInputStream()) {
                byte[] bytes = input.readNBytes(16385);
                if (bytes.length > 16384) throw new IllegalStateException("Invalid receiver reply");
                return new String(bytes, StandardCharsets.UTF_8);
            }
        } finally { connection.disconnect(); }
    }
}

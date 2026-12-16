package se.farmfield.healthbridge;

import org.junit.Test;
import static org.junit.Assert.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

public class ReceiverRecoveryTest {
    static final class Fake implements ReceiverRecovery.Receiver {
        boolean alive, recoverable = true; int restarts;
        public boolean responds() { return alive; }
        public void restart() throws Exception { restarts++; if (!recoverable) throw new IOException(); alive = true; }
    }
    @Test public void healthyReceiverIsNotRestarted() {
        Fake receiver = new Fake(); receiver.alive = true;
        assertTrue(ReceiverRecovery.check(receiver)); assertEquals(0, receiver.restarts);
    }
    @Test public void deadReceiverIsRestartedAndCheckedAgain() {
        Fake receiver = new Fake();
        assertTrue(ReceiverRecovery.check(receiver)); assertEquals(1, receiver.restarts);
        assertTrue(ReceiverRecovery.check(receiver)); assertEquals(1, receiver.restarts);
    }
    @Test public void failedStartIsNotReportedReadyAndCanRecoverNextTime() {
        Fake receiver = new Fake(); receiver.recoverable = false;
        assertFalse(ReceiverRecovery.check(receiver)); assertEquals(1, receiver.restarts);
        receiver.recoverable = true;
        assertTrue(ReceiverRecovery.check(receiver)); assertEquals(2, receiver.restarts);
    }
    @Test public void probeUsesAuthenticatedReadOnlyHttpRatherThanProcessStatus() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            var requests = Executors.newSingleThreadExecutor();
            try {
                Future<String> request = requests.submit(() -> {
                    try (Socket socket = listener.accept()) {
                        var reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
                        StringBuilder headers = new StringBuilder(); String line;
                        while ((line = reader.readLine()) != null && !line.isEmpty()) headers.append(line).append('\n');
                        byte[] body = "{\"receiver\":\"listening\"}".getBytes(StandardCharsets.UTF_8);
                        socket.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                        socket.getOutputStream().write(body); socket.getOutputStream().flush();
                        return headers.toString();
                    }
                });
                assertEquals("{\"receiver\":\"listening\"}", BridgeProbe.read(listener.getLocalPort(), "unit-test-token"));
                String sent = request.get(3, TimeUnit.SECONDS);
                assertTrue(sent.startsWith("GET /health HTTP/1.1\n"));
                assertTrue(sent.contains("Authorization: Bearer unit-test-token"));
                assertFalse(sent.contains("/meal"));
            } finally { requests.shutdownNow(); }
        }
    }
    @Test public void stoppedListenerFailsTheRealProbe() throws Exception {
        int port;
        try (ServerSocket listener = new ServerSocket(0)) { port = listener.getLocalPort(); }
        try { BridgeProbe.read(port, "unit-test-token"); fail("Stopped listener must fail"); }
        catch (IOException expected) { }
    }
}

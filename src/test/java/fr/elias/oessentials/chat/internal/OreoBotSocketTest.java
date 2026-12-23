package fr.elias.oessentials.chat.internal;

import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class OreoBotSocketTest {
    private static final String TOKEN = "0123456789abcdef";

    @Test void refusesBadSettings() {
        assertEquals(URI.create("ws://bot:8090/oessentials"), OreoBotSocket.address("ws://bot:8090"));
        assertEquals(URI.create("wss://bot/x"), OreoBotSocket.address("wss://bot/x"));
        for (String bad : new String[] {"", "http://bot", "ws://user:pass@bot", "bot:8090"}) {
            assertThrows(IllegalArgumentException.class, () -> OreoBotSocket.address(bad), bad);
        }
        assertThrows(IllegalArgumentException.class, () -> socket("ws://bot", "short", new LinkedBlockingQueue<>()));
    }

    @Test void deliversAnswersAndReconnects() throws Exception {
        var received = new LinkedBlockingQueue<String>();
        try (var server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
             var client = socket("ws://127.0.0.1:" + server.getLocalPort(), TOKEN, received)) {
            server.setSoTimeout(10_000);
            client.setQuestions(question -> question.equals("players") ? CompletableFuture.completedFuture("{}") : null);
            client.send("CTRL;;EVENT;;start"); // before the first connection
            client.send("chat that is dropped");
            client.start();
            try (var bot = new Bot(server.accept())) {
                assertTrue(bot.request.contains("GET /oessentials "), bot.request);
                assertTrue(bot.request.contains("Authorization: Bearer " + TOKEN), bot.request);
                assertEquals("CTRL;;EVENT;;start", bot.read());
                for (int i = 0; i < 50; i++) client.send("message " + i);
                for (int i = 0; i < 50; i++) assertEquals("message " + i, bot.read());
                bot.write("hello é");
                assertEquals("hello é", received.poll(5, TimeUnit.SECONDS));
                bot.write("ASK;;7;;players");
                assertEquals("ANSWER;;7;;{}", bot.read());
                bot.write("ASK;;8;;other");
                assertEquals("ANSWER;;8;;", bot.read());
            }
            try (var bot = new Bot(server.accept())) { // connects again by itself
                bot.write("welcome back"); // the client is connected once this arrives
                assertEquals("welcome back", received.poll(5, TimeUnit.SECONDS));
                client.send("again");
                assertEquals("again", bot.read());
                client.send("STOP");
                client.close(); // lets the last message leave
                assertEquals("STOP", bot.read());
            }
            assertNull(received.poll());
        }
    }

    @Test void linksAccounts() throws Exception {
        var player = java.util.UUID.fromString("11111111-2222-3333-4444-555555555555");
        var received = new LinkedBlockingQueue<String>();
        try (var server = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
             var client = socket("ws://127.0.0.1:" + server.getLocalPort(), TOKEN, received)) {
            server.setSoTimeout(10_000);
            assertTrue(client.linkedTo(player).isCompletedExceptionally(), "not connected yet");
            client.start();
            try (var bot = new Bot(server.accept())) {
                bot.write("ready");
                assertEquals("ready", received.poll(5, TimeUnit.SECONDS));
                var status = client.linkedTo(player);
                assertEquals("CTRL;;LINK;;1;;" + player, bot.read());
                var link = client.confirm(player, "Steve", "ABC234");
                assertEquals("CTRL;;LINK;;2;;" + player + ";;ABC234;;U3RldmU=", bot.read());
                bot.write("LINKED;;9;;5"); // nobody asked
                bot.write("LINKED;;2;;200000000000000001");
                assertEquals("200000000000000001", link.get(5, TimeUnit.SECONDS));
                bot.write("LINKED;;1;;");
                assertNull(status.get(5, TimeUnit.SECONDS));
                assertNull(client.confirm(player, "Steve", "a;;b").get(5, TimeUnit.SECONDS), "never sent");
                var refused = client.confirm(player, "Steve", "ABC235");
                assertTrue(bot.read().startsWith("CTRL;;LINK;;3;;"));
                bot.write("LINKED;;3;;error");
                assertThrows(java.util.concurrent.ExecutionException.class, () -> refused.get(5, TimeUnit.SECONDS));
                var cut = client.linkedTo(player);
                bot.read();
                bot.close();
                assertThrows(java.util.concurrent.ExecutionException.class, () -> cut.get(5, TimeUnit.SECONDS));
            }
            assertNull(received.poll());
        }
    }

    private static OreoBotSocket socket(String url, String token, LinkedBlockingQueue<String> received) {
        return new OreoBotSocket(url, token, received::add, Logger.getAnonymousLogger());
    }

    /** The bot's side of one connection; short text frames only. */
    private static final class Bot implements AutoCloseable {
        private final Socket socket;
        private final DataInputStream in;
        final String request;

        Bot(Socket socket) throws Exception {
            this.socket = socket;
            socket.setSoTimeout(10_000);
            in = new DataInputStream(socket.getInputStream());
            var head = new StringBuilder();
            while (!head.toString().endsWith("\r\n\r\n")) head.append((char) in.readUnsignedByte());
            request = head.toString();
            String key = request.lines().filter(l -> l.toLowerCase().startsWith("sec-websocket-key:")).findFirst().orElseThrow()
                    .split(":", 2)[1].trim();
            String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1")
                    .digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes(StandardCharsets.US_ASCII)));
            socket.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                    + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        }

        String read() throws IOException {
            assertEquals(0x81, in.readUnsignedByte(), "one whole text frame");
            int length = in.readUnsignedByte() & 127;
            assertTrue(length < 126);
            byte[] mask = in.readNBytes(4), body = in.readNBytes(length);
            for (int i = 0; i < length; i++) body[i] ^= mask[i & 3];
            return new String(body, StandardCharsets.UTF_8);
        }

        void write(String text) throws IOException {
            byte[] body = text.getBytes(StandardCharsets.UTF_8), frame = new byte[body.length + 2];
            frame[0] = (byte) 0x81;
            frame[1] = (byte) body.length;
            System.arraycopy(body, 0, frame, 2, body.length);
            socket.getOutputStream().write(frame);
        }

        @Override public void close() throws IOException { socket.close(); }
    }
}

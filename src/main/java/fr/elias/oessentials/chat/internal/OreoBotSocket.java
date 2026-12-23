package fr.elias.oessentials.chat.internal;

import fr.elias.oessentials.discord.api.AccountLinks;
import fr.elias.oessentials.discord.api.BotQuestions;
import fr.elias.oessentials.shared.Throwables;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * The connection to OreoBot that replaces RabbitMQ: the bot listens, every server connects to it and
 * the bot passes chat on to the other servers. The messages are those of the RabbitMQ exchange;
 * {@code ASK;;<id>;;<question>}, {@code ANSWER;;<id>;;<json>}, {@code PING} and {@code PONG} exist only here,
 * and so do the account links: {@code CTRL;;LINK;;<id>;;<uuid>[;;<code>;;<name>]} and {@code LINKED;;<id>;;<discord id>}.
 * They start with CTRL because every released version of the bot ignores control messages it does not know.
 */
final class OreoBotSocket implements AutoCloseable, AccountLinks {
    private static final int MAX_MESSAGE = 256 * 1024;
    private static final int MAX_WAITING = 500;
    private static final int LINK_SECONDS = 10;

    private final URI address;
    private final String token;
    private final Consumer<String> onMessage;
    private final Logger log;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private final ScheduledExecutorService timer = Executors.newSingleThreadScheduledExecutor(work -> {
        Thread thread = new Thread(work, "OreoBot-WebSocket");
        thread.setDaemon(true);
        return thread;
    });

    // Used on the timer thread only.
    private boolean connecting;
    private boolean reported;
    private long nextAttempt;
    private int retrySeconds = 2;
    private int waiting;
    private long lastPing = System.nanoTime();
    private CompletableFuture<?> lastSend = CompletableFuture.completedFuture(null);

    private volatile WebSocket socket;
    private volatile long lastReceived;
    private volatile boolean closed;
    private volatile BotQuestions questions;
    private final Map<String, CompletableFuture<String>> linkRequests = new ConcurrentHashMap<>();
    private final AtomicLong linkRequest = new AtomicLong();
    /** The first message from before the first connection: normally that this server has started. */
    private volatile String first;
    private volatile boolean neverConnected = true;
    private final long created = System.nanoTime();

    OreoBotSocket(String url, String token, Consumer<String> onMessage, Logger log) {
        this.address = address(url);
        if (token == null || token.length() < 16) {
            throw new IllegalArgumentException("oreobot.websocket.token needs at least 16 characters, the same as in OreoBot");
        }
        this.token = token;
        this.onMessage = onMessage;
        this.log = log;
    }

    static URI address(String url) {
        URI uri = URI.create(url == null ? "" : url.trim());
        if (!"ws".equals(uri.getScheme()) && !"wss".equals(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null) {
            throw new IllegalArgumentException("oreobot.websocket.url must look like ws://host:port");
        }
        return uri.getRawPath() == null || uri.getRawPath().isEmpty() || uri.getRawPath().equals("/")
                ? uri.resolve("/oessentials") : uri;
    }

    void setQuestions(BotQuestions questions) { this.questions = questions; }

    boolean connected() { return socket != null; }

    void start() { timer.scheduleWithFixedDelay(this::tick, 0, 1, TimeUnit.SECONDS); }

    private void tick() {
        long now = System.nanoTime();
        WebSocket current = socket;
        if (current != null) {
            if (now - lastReceived > TimeUnit.SECONDS.toNanos(45)) {
                lost(current, "no answer");
            } else if (now - lastPing > TimeUnit.SECONDS.toNanos(10)) {
                lastPing = now;
                enqueue(current, () -> current.sendText("PING", true));
            }
            return;
        }
        if (connecting || closed || now < nextAttempt) return;
        connecting = true;
        http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10))
                .header("Authorization", "Bearer " + token)
                .buildAsync(address, new Listener())
                .whenComplete((opened, problem) -> onTimer(() -> {
                    connecting = false;
                    if (problem == null) {
                        retrySeconds = 2;
                        reported = false;
                        return;
                    }
                    nextAttempt = System.nanoTime() + TimeUnit.SECONDS.toNanos(retrySeconds);
                    retrySeconds = Math.min(30, retrySeconds * 2);
                    if (!reported) log.warning("[OreoBot] Cannot connect to " + address + ", trying again: " + Throwables.describe(problem));
                    reported = true;
                }));
    }

    private void onTimer(Runnable work) {
        if (!closed) try {
            timer.execute(work);
        } catch (java.util.concurrent.RejectedExecutionException stopped) { /* closing */ }
    }

    /** Chat that cannot be delivered now is dropped, as with RabbitMQ. */
    void send(String text) {
        WebSocket current = socket;
        if (current != null) onTimer(() -> enqueue(current, () -> current.sendText(text, true)));
        else if (neverConnected && first == null) first = text;
    }

    @Override public CompletableFuture<String> linkedTo(UUID player) { return askLink(player.toString()); }

    @Override public CompletableFuture<String> confirm(UUID player, String name, String code) {
        if (!code.matches("[A-Z0-9]{6}")) return CompletableFuture.completedFuture(null);
        return askLink(player + ";;" + code + ";;" + Base64.getEncoder().encodeToString(name.getBytes(StandardCharsets.UTF_8)));
    }

    private CompletableFuture<String> askLink(String what) {
        if (closed || !connected()) return CompletableFuture.failedFuture(new IllegalStateException("not connected to OreoBot"));
        String id = Long.toString(linkRequest.incrementAndGet());
        var answer = new CompletableFuture<String>();
        linkRequests.put(id, answer);
        answer.orTimeout(LINK_SECONDS, TimeUnit.SECONDS).whenComplete((done, problem) -> linkRequests.remove(id));
        send("CTRL;;LINK;;" + id + ";;" + what);
        return answer;
    }

    private void linkAnswered(String message) {
        String[] parts = message.split(";;", 3);
        var answer = parts.length < 3 ? null : linkRequests.get(parts[1]);
        if (answer == null) return;
        if (parts[2].isEmpty()) answer.complete(null);
        else if (parts[2].matches("[0-9]{1,20}")) answer.complete(parts[2]);
        else answer.completeExceptionally(new IllegalStateException("OreoBot could not read or store the link"));
    }

    private void failLinks(String why) {
        linkRequests.values().forEach(answer -> answer.completeExceptionally(new IllegalStateException(why)));
    }

    /** A WebSocket takes one message at a time. */
    private void enqueue(WebSocket target, java.util.function.Supplier<CompletableFuture<WebSocket>> message) {
        if (socket != target || waiting >= MAX_WAITING) return;
        waiting++;
        lastSend = lastSend.handle((done, problem) -> null).thenCompose(ready -> message.get())
                .whenComplete((done, problem) -> onTimer(() -> {
                    waiting--;
                    if (problem != null) lost(target, Throwables.describe(problem));
                }));
    }

    private void lost(WebSocket which, String why) {
        which.abort();
        if (socket != which) return;
        socket = null;
        failLinks("connection to OreoBot lost");
        if (!closed) log.warning("[OreoBot] Connection lost: " + why);
    }

    private void received(String message) {
        if (message.equals("PONG")) return;
        if (message.startsWith("LINKED;;")) {
            linkAnswered(message);
            return;
        }
        if (!message.startsWith("ASK;;")) {
            onMessage.accept(message);
            return;
        }
        String[] parts = message.split(";;", 3);
        var answers = questions;
        if (parts.length < 3) return;
        CompletableFuture<String> answer = answers == null ? null : answers.answer(parts[2]);
        if (answer == null) {
            send("ANSWER;;" + parts[1] + ";;");
            return;
        }
        answer.whenComplete((json, problem) -> {
            if (problem != null) log.warning("[OreoBot] Could not answer: " + Throwables.describe(problem));
            send("ANSWER;;" + parts[1] + ";;" + (json == null ? "" : json));
        });
    }

    private final class Listener implements WebSocket.Listener {
        private final StringBuilder text = new StringBuilder();

        @Override public void onOpen(WebSocket opened) {
            if (closed) { opened.abort(); return; }
            lastReceived = System.nanoTime();
            socket = opened;
            log.info("[OreoBot] Connected to " + address);
            opened.request(1);
            String early = first;
            neverConnected = false;
            first = null;
            if (early != null && System.nanoTime() - created < TimeUnit.MINUTES.toNanos(5)) send(early);
        }

        @Override public CompletionStage<?> onText(WebSocket from, CharSequence part, boolean last) {
            lastReceived = System.nanoTime();
            if (text.length() + part.length() > MAX_MESSAGE) {
                lost(from, "message too long");
                return null;
            }
            text.append(part);
            if (last) {
                String message = text.toString();
                text.setLength(0);
                try {
                    received(message);
                } catch (RuntimeException problem) {
                    log.warning("[OreoBot] Could not handle a message: " + Throwables.describe(problem));
                }
            }
            from.request(1);
            return null;
        }

        @Override public CompletionStage<?> onClose(WebSocket from, int status, String reason) {
            lost(from, "closed by the bot (" + status + ")");
            return null;
        }

        @Override public void onError(WebSocket from, Throwable problem) { lost(from, Throwables.describe(problem)); }
    }

    /** Gives messages that were just sent (server stopped) a moment to leave. */
    @Override public void close() {
        WebSocket current = socket;
        if (current != null) {
            try {
                timer.submit(() -> lastSend).get(1, TimeUnit.SECONDS).get(1, TimeUnit.SECONDS);
                current.sendClose(WebSocket.NORMAL_CLOSURE, "").get(1, TimeUnit.SECONDS);
            } catch (Exception late) { /* closed below */ }
        }
        closed = true;
        timer.shutdownNow();
        if (current != null) current.abort();
        socket = null;
        failLinks("OEssentials is stopping");
        http.shutdownNow();
    }
}

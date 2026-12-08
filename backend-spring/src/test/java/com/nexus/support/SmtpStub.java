package com.nexus.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

/**
 * A minimal local SMTP server for tests: the application's real JavaMailSender connects to
 * it and delivers messages, which are kept in memory. It can also refuse every message, to
 * test SMTP failures. It is the only replacement for the mail service.
 */
public final class SmtpStub implements AutoCloseable {

    /** A received message: envelope recipients and the raw DATA (headers + body). */
    public record Message(List<String> recipients, String data) {

        public String subject() {
            for (String line : data.split("\r\n")) {
                if (line.startsWith("Subject: ")) {
                    return line.substring("Subject: ".length());
                }
            }
            return "";
        }

        /** The body, with quoted-printable soft line breaks and =XX escapes decoded (ASCII content). */
        public String body() {
            int start = data.indexOf("\r\n\r\n");
            String raw = start < 0 ? data : data.substring(start + 4);
            if (!data.contains("quoted-printable")) {
                return raw;
            }
            String joined = raw.replace("=\r\n", "");
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < joined.length(); i++) {
                char c = joined.charAt(i);
                if (c == '=' && i + 2 < joined.length()) {
                    try {
                        out.append((char) Integer.parseInt(joined.substring(i + 1, i + 3), 16));
                        i += 2;
                        continue;
                    } catch (RuntimeException ignored) {
                        // not an escape
                    }
                }
                out.append(c);
            }
            return out.toString();
        }
    }

    private final ServerSocket server;
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final List<Message> messages = new CopyOnWriteArrayList<>();
    private volatile boolean refuseAll;

    public SmtpStub() {
        try {
            server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
        pool.execute(this::acceptLoop);
    }

    public int port() {
        return server.getLocalPort();
    }

    public void reset() {
        messages.clear();
        refuseAll = false;
    }

    /** Makes every delivery fail with a permanent SMTP error. */
    public void refuseAll(boolean refuse) {
        refuseAll = refuse;
    }

    public List<Message> messages() {
        return List.copyOf(messages);
    }

    public List<Message> messagesTo(String recipient) {
        List<Message> result = new ArrayList<>();
        for (Message message : messages) {
            if (message.recipients().contains(recipient)) {
                result.add(message);
            }
        }
        return result;
    }

    /** Waits until a received message matches, failing after the timeout. */
    public Message await(Predicate<Message> condition, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            for (Message message : messages) {
                if (condition.test(message)) {
                    return message;
                }
            }
            try {
                Thread.sleep(25);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        throw new AssertionError("No matching email within " + timeout + "; received: "
                + messages.stream().map(Message::subject).toList());
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                pool.execute(() -> session(socket));
            } catch (IOException ex) {
                return;
            }
        }
    }

    private void session(Socket socket) {
        try (socket;
             BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                     StandardCharsets.UTF_8));
             OutputStream out = socket.getOutputStream()) {
            reply(out, "220 localhost SMTP stub");
            List<String> recipients = new ArrayList<>();
            String line;
            while ((line = in.readLine()) != null) {
                String command = line.length() >= 4 ? line.substring(0, 4).toUpperCase() : line.toUpperCase();
                switch (command) {
                    case "EHLO", "HELO" -> reply(out, "250 localhost");
                    case "MAIL" -> {
                        recipients.clear();
                        reply(out, refuseAll ? "554 5.7.1 Delivery refused (test)" : "250 OK");
                    }
                    case "RCPT" -> {
                        int lt = line.indexOf('<');
                        int gt = line.indexOf('>');
                        recipients.add(line.substring(lt + 1, gt));
                        reply(out, "250 OK");
                    }
                    case "DATA" -> {
                        reply(out, "354 End data with <CR><LF>.<CR><LF>");
                        StringBuilder data = new StringBuilder();
                        String dataLine;
                        while ((dataLine = in.readLine()) != null && !".".equals(dataLine)) {
                            data.append(dataLine.startsWith("..") ? dataLine.substring(1) : dataLine).append("\r\n");
                        }
                        messages.add(new Message(List.copyOf(recipients), data.toString()));
                        reply(out, "250 OK queued");
                    }
                    case "RSET", "NOOP" -> reply(out, "250 OK");
                    case "QUIT" -> {
                        reply(out, "221 Bye");
                        return;
                    }
                    default -> reply(out, "502 Command not implemented");
                }
            }
        } catch (IOException ignored) {
            // client went away
        }
    }

    private static void reply(OutputStream out, String line) throws IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
    }

    @Override
    public void close() {
        try {
            server.close();
        } catch (IOException ignored) {
            // closing
        }
        pool.shutdownNow();
    }
}

package me.firestone82.solaxmanager.report;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** A mail server that takes the first email and never answers it, then works. */
final class SilentOnceSmtpServer implements AutoCloseable {

    /** Who each email was for, in order. */
    final List<String> recipients = new CopyOnWriteArrayList<>();

    private final ServerSocket server = new ServerSocket(0);

    SilentOnceSmtpServer() throws IOException {
        Thread.ofVirtual().start(() -> {
            try {
                for (boolean silent = true; ; silent = false) {
                    serve(server.accept(), silent);
                }
            } catch (IOException e) {
                // closed
            }
        });
    }

    int port() {
        return server.getLocalPort();
    }

    private void serve(Socket client, boolean silent) throws IOException {
        try (client; var in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.UTF_8))) {
            answer(client, "220 test");
            boolean data = false;
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                if (data) {
                    if (!line.equals(".")) continue;
                    data = false;
                    if (!silent) answer(client, "250 ok");
                } else if (line.startsWith("DATA")) {
                    data = true;
                    answer(client, "354 go on");
                } else {
                    if (line.startsWith("RCPT TO:")) recipients.add(line.substring(9, line.indexOf('>')));
                    answer(client, line.startsWith("QUIT") ? "221 bye" : "250 ok");
                }
            }
        }
    }

    private static void answer(Socket client, String line) throws IOException {
        client.getOutputStream().write((line + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    @Override
    public void close() throws IOException {
        server.close();
    }
}

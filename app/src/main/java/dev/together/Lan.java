package dev.together;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

class Lan implements AutoCloseable {
  static final String LABEL = "ac", DOMAIN = LABEL + ".local";
  static final int PORT = 8080;
  final Control control;
  final Diagnostics diagnostics;
  final Thread listener;

  boolean listening() {
    return listener.isAlive() && server.isBound() && !server.isClosed();
  }

  final byte[] html;
  final ServerSocket server;
  final String host;
  final ThreadPoolExecutor pool =
      new ThreadPoolExecutor(0, 8, 10, TimeUnit.SECONDS, new SynchronousQueue<>());

  Lan(InetAddress ip, int port, Control control, byte[] html) throws IOException {
    this(ip, port, control, html, new Diagnostics("{}"));
  }

  Lan(InetAddress ip, int port, Control control, byte[] html, Diagnostics diagnostics)
      throws IOException {
    this.diagnostics = diagnostics;
    this.control = control;
    this.html = html;
    server = new ServerSocket(port, 12, ip);
    host = ip.getHostAddress() + ":" + server.getLocalPort();
    listener = new Thread(this::listen, "wifi-http");
    listener.start();
  }

  void listen() {
    while (!server.isClosed())
      try {
        Socket socket = server.accept();
        try {
          pool.execute(() -> handle(socket));
        } catch (RejectedExecutionException e) {
          socket.close();
        }
      } catch (IOException e) {
        close();
      }
  }

  void handle(Socket socket) {
    try (Socket s = socket) {
      s.setSoTimeout(2500);
      BufferedInputStream in = new BufferedInputStream(s.getInputStream());
      ByteArrayOutputStream header = new ByteArrayOutputStream();
      int suffix = 0;
      long deadline = System.nanoTime() + 4000000000L;
      while (suffix != 0x0d0a0d0a) {
        int b = in.read();
        if (b < 0 || header.size() > 8192 || System.nanoTime() > deadline) return;
        header.write(b);
        suffix = (suffix << 8) | b;
      }
      String[] lines = header.toString("US-ASCII").split("\r\n");
      String[] first = lines[0].split(" ");
      if (first.length != 3) return;
      Map<String, String> h = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
      for (int i = 1; i < lines.length; i++) {
        int j = lines[i].indexOf(':');
        if (j < 1
            || h.put(lines[i].substring(0, j).trim(), lines[i].substring(j + 1).trim()) != null)
          return;
      }
      String path = first[1];
      boolean post = first[0].equals("POST");
      String authority = h.get("host");
      if (!(host.equals(authority)
              || (DOMAIN + ":" + server.getLocalPort()).equalsIgnoreCase(authority))
          || h.containsKey("Transfer-Encoding")
          || ((post || h.containsKey("origin"))
              && !("http://" + authority).equalsIgnoreCase(h.get("origin")))) {
        respond(s, 403, null);
        return;
      }
      if (first[0].equals("GET") && path.equals("/")) {
        note(!host.equals(authority), path, 200, null);
        respond(s, 200, html);
        return;
      }
      if (!(post
              && (path.equals("/api/send") || path.equals("/api/pair"))
              && "application/json".equalsIgnoreCase(h.get("content-type"))
          || first[0].equals("GET") && path.equals("/api/state"))) {
        respond(s, 405, null);
        return;
      }
      JSONObject req = new JSONObject(), out = new JSONObject();
      if (post) {
        int n = Integer.parseInt(h.get("Content-Length"));
        if (n < 2 || n > 2048) {
          respond(s, 413, null);
          return;
        }
        byte[] data = new byte[n];
        new DataInputStream(in).readFully(data);
        req = new JSONObject(new String(data, StandardCharsets.UTF_8));
      }
      String auth = h.get("Authorization");
      int status;
      synchronized (control) {
        if (server.isClosed() || System.nanoTime() > deadline) return;
        status =
            control.api(
                path,
                auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : "",
                req,
                out);
        // Write outside the control lock.
      }
      if (status != 401)
        note(
            !host.equals(authority),
            path,
            status,
            status == 200 && path.equals("/api/state") ? out : null);
      respond(s, status, out.toString().getBytes(StandardCharsets.UTF_8));
    } catch (Exception ignored) {
    }
  }

  private void note(boolean domain, String path, int status, JSONObject output) {
    try {
      diagnostics.request(domain, path, status);
      if (output != null) output.put("diagnostics", diagnostics.snapshot());
    } catch (Exception ignored) {
      // Diagnostics must never interrupt control or cause an ambiguous send.
    }
  }

  void respond(Socket s, int status, byte[] data) throws IOException {
    boolean page = data == html;
    if (data == null) data = "{}".getBytes(StandardCharsets.UTF_8);
    OutputStream o = s.getOutputStream();
    o.write(
        ("HTTP/1.1 "
                + status
                + (status == 200 ? " OK" : " Error")
                + "\r\nContent-Type: "
                + (page ? "text/html" : "application/json")
                + "; charset=utf-8\r\nContent-Length: "
                + data.length
                + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Content-Security-Policy: default-src 'self'; script-src 'unsafe-inline';"
                + " style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'\r\n"
                + "Connection: close\r\n\r\n")
            .getBytes(StandardCharsets.US_ASCII));
    o.write(data);
    o.flush();
  }

  public void close() {
    try {
      server.close();
    } catch (IOException ignored) {
    }
    pool.shutdownNow();
  }
}

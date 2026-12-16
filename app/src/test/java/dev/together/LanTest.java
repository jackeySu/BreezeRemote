package dev.together;

import static org.junit.Assert.*;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import org.json.*;
import org.junit.*;

public class LanTest {
  Control c;
  Lan server;

  String base;

  @Before
  public void init() throws Exception {
    c =
        new Control(
            new JSONObject(),
            v -> {},
            f -> {
              throw new AssertionError("unexpected hardware");
            });
    server = new Lan(InetAddress.getByName("127.0.0.1"), 0, c, "hello".getBytes());
    base = "http://" + server.host;
  }

  @After
  public void stop() {
    server.close();
  }

  static class Reply {
    String raw;

    int statusCode() {
      return Integer.parseInt(raw.split(" ")[1]);
    }

    String body() {
      return raw.split("\r\n\r\n")[1];
    }
  }

  Reply call(String route, String token, String body, String origin) throws Exception {
    return request(server.host, route, token, body, origin);
  }

  Reply request(String host, String route, String token, String body, String origin)
      throws Exception {
    try (Socket socket = new Socket("127.0.0.1", server.server.getLocalPort())) {
      socket.setSoTimeout(5000);
      String req =
          (body == null ? "GET" : "POST")
              + " "
              + route
              + " HTTP/1.1\r\nHost: "
              + host
              + "\r\nAuthorization: Bearer "
              + token
              + "\r\nOrigin: "
              + origin
              + "\r\nContent-Type: application/json\r\nContent-Length: "
              + (body == null ? 0 : body.length())
              + "\r\n\r\n"
              + (body == null ? "" : body);
      socket.getOutputStream().write(req.getBytes());
      ByteArrayOutputStream data = new ByteArrayOutputStream();
      int b;
      while ((b = socket.getInputStream().read()) != -1) data.write(b);
      Reply r = new Reply();
      r.raw = data.toString();
      return r;
    }
  }

  @Test
  public void localNameAndIpShareState() throws Exception {
    String name = "ac.local:" + server.server.getLocalPort(), origin = "http://" + name;
    assertEquals("hello", request(name, "/", "", null, origin).body());
    c.pairWindow();
    String data = "{\"code\":\"" + c.code + "\"}";
    assertEquals(403, request(name, "/api/pair", "", data, base).statusCode());
    assertEquals(403, request(server.host, "/api/pair", "", data, origin).statusCode());
    for (String bad : new String[] {"x." + name, "ac.local:0", name + ".example"})
      assertEquals(403, request(bad, "/api/pair", "", data, "http://" + bad).statusCode());
    String key =
        new JSONObject(request(name, "/api/pair", "", data, origin).body()).getString("token");
    assertEquals(200, request(name, "/api/send", key, body, origin).statusCode());
    assertEquals(
        1,
        new JSONObject(call("/api/state", key, null, base).body())
            .getJSONObject("state")
            .getInt("revision"));
  }

  String pair() throws Exception {
    c.pairWindow();
    String b = "{\"code\":\"" + c.code + "\"}";
    String token = new JSONObject(call("/api/pair", "", b, base).body()).getString("token");
    assertEquals(429, call("/api/pair", "", b, base).statusCode());
    return token;
  }

  String body =
      "{\"requestId\":\"unique-id\",\"power\":true,\"mode\":\"cool\",\"fan\":\"auto\",\"tempC\":26,\"baseRevision\":0}";

  int send(String key, String data) throws Exception {
    return call("/api/send", key, data, base).statusCode();
  }

  @Test
  public void concurrentClients() throws Exception {
    String a = pair(), b = pair();
    ExecutorService pool = Executors.newFixedThreadPool(2);
    try {
      Future<Integer> x = pool.submit(() -> send(a, body)), y = pool.submit(() -> send(b, body));
      assertEquals(609, x.get() + y.get());
      assertTrue(x.get() == 200 || y.get() == 200);
      assertEquals(1, c.rev());
      assertEquals(409, send(a, body));
      for (String k : new String[] {a, b}) {
        JSONObject state =
            new JSONObject(call("/api/state", k, null, base).body()).getJSONObject("state");
        assertTrue(state.getBoolean("sim"));
        assertEquals(26, state.getJSONObject("last").getInt("tempC"));
      }
    } finally {
      pool.shutdownNow();
    }
  }

  @Test
  public void guard() throws Exception {
    String a = pair();
    assertEquals(401, send("bad", body));
    assertEquals(403, call("/api/send", a, body, "http://example.org").statusCode());
    assertEquals(405, call("/api/send", a, null, base).statusCode());
    assertEquals(422, send(a, body.replace("26", "16")));
    assertEquals(422, send(a, body.replace("cool", "bad")));
    assertEquals(422, send(a, body.replace("auto", "bad")));
    assertEquals(0, c.rev());
    c.configure(false, IrEncoder.MIDEA, false);
    assertEquals(403, send(a, body));
    c.revoke(a);
    assertEquals(401, send(a, body));
  }

  @Test
  public void failure() throws Exception {
    c =
        new Control(
            new JSONObject(),
            v -> {},
            f -> {
              throw new IllegalStateException();
            });
    c.configure(false, IrEncoder.COOLIX, true);
    assertEquals(503, c.transmit(new AcState(true, 25)));
    assertEquals(1, c.rev());
    assertFalse(c.state().has("last"));
  }

  @Test
  public void remoteCommands() throws Exception {
    String token = pair();
    assertEquals(422, send(token, body.replace("cool", "dry").replace("auto", "high")));
    assertEquals(200, send(token, body.replace("cool", "heat").replace("auto", "medium")));
    JSONObject key =
        new JSONObject()
            .put("action", "feature")
            .put("key", "eco")
            .put("on", true)
            .put("requestId", "feature1")
            .put("baseRevision", 1);
    assertEquals(200, send(token, key.toString()));
    assertEquals(409, send(token, key.toString()));
    assertEquals("heat", c.last().getString("mode"));
    key.remove("key");
    key.put("action", "timer")
        .put("tempC", 26)
        .put("minutes", 90)
        .put("baseRevision", 2)
        .put("requestId", "timer001");
    assertEquals(422, send(token, key.toString()));
    key.put("on", false);
    assertEquals(200, send(token, key.toString()));
    assertEquals(3, c.rev());
    assertEquals("heat", c.last().getString("mode"));
  }

  @Test
  public void pairedDiagnostics() throws Exception {
    assertTrue(server.listening());
    String key = pair();
    Reply denied = call("/api/state", "", null, base);
    assertEquals(401, denied.statusCode());
    assertFalse(denied.raw.contains("diagnostics"));
    long revision = c.rev();
    JSONObject report =
        new JSONObject(call("/api/state", key, null, base).body()).getJSONObject("diagnostics");
    assertFalse(report.toString().contains(key));
    assertTrue(report.getString("requests").contains("IP · 状态 · 200"));
    assertEquals(revision, c.rev());
    server.close();
    assertFalse(server.listening());
  }

  @Test
  public void savedHistoryAndFirstRequest() throws Exception {
    Diagnostics d = new Diagnostics("invalid");
    d.started("手动启动");
    d.started("系统重建");
    d.started("开机恢复");
    for (int i = 0; i < 14; i++) d.event("test-" + i);
    d.records.put("last", System.currentTimeMillis() - 72000);
    d.request(true, "/", 200);
    d.request(false, "/api/state", 200);
    Diagnostics restored = new Diagnostics(d.records.toString());
    assertEquals(12, restored.records.getJSONArray("events").length());
    assertEquals(2, restored.records.getInt("recoveries"));
    assertTrue(restored.snapshot().getString("history").contains("test-13"));
    assertTrue(restored.records.getString("afterGap").contains("域名 · 首页 · 200"));
    assertTrue(restored.records.getString("request").contains("IP · 状态 · 200"));
  }
}

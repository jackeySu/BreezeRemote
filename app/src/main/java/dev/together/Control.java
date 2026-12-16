package dev.together;

import java.security.SecureRandom;
import java.util.*;
import java.util.function.Consumer;
import org.json.*;

class Control {
  final JSONObject db;
  final Consumer<String> persist;
  final IrTransmitter real;
  final Fake fake = new Fake();
  final SecureRandom random = new SecureRandom();
  final Map<String, Boolean> seen = new LinkedHashMap<>();
  volatile String result = "等待手动测试";
  volatile String code = "";
  long until, nextAttempt;
  int attempts;

  Control(JSONObject db, Consumer<String> persist, IrTransmitter real) {
    this.db = db;
    this.persist = persist;
    this.real = real;
  }

  boolean sim() {
    return db.optBoolean("sim", true);
  }

  IrEncoder protocol() {
    return IrEncoder.valueOf(db.optString("ir", "COOLIX"));
  }

  long rev() {
    return db.optLong("rev");
  }

  boolean enabled() {
    return sim() || db.optBoolean("confirmed");
  }

  JSONObject clients() {
    return db.optJSONObject("clients") == null ? new JSONObject() : db.optJSONObject("clients");
  }

  void save() throws JSONException {
    db.put("rev", rev() + 1);
    persist.accept(db.toString());
  }

  synchronized void configure(boolean sim, IrEncoder ir, boolean confirmed) throws JSONException {
    db.put("sim", sim).put("ir", ir.name()).put("confirmed", !sim && confirmed);
    save();
  }

  synchronized void pairWindow() {
    code = String.valueOf(100000 + random.nextInt(900000));
    until = System.nanoTime() + 120000000000L;
    attempts = 5;
    nextAttempt = 0;
  }

  synchronized void revoke(String token) throws JSONException {
    clients().remove(token);
    save();
  }

  synchronized AcState timerTarget() {
    JSONObject record = last();
    if (protocol() != IrEncoder.COOLIX
        || record == null
        || !"COOLIX".equals(record.optString("protocol"))
        || !record.optBoolean("power")) return null;
    try {
      return AcState.parse(record);
    } catch (JSONException | IllegalArgumentException invalid) {
      return null;
    }
  }

  synchronized int timer(boolean on, int minutes, int temp) throws JSONException {
    if (protocol() != IrEncoder.COOLIX || !IrEncoder.supportsTimer(on, minutes)) return 422;
    AcState target = timerTarget();
    if (!on && (target == null || target.temp != temp)) return 422;
    String label =
        "空调定时" + (on ? "开" : "关") + " · " + minutes + " 分钟" + (on ? "" : " · " + target.label());
    return emit(
        on ? IrEncoder.timerOn(minutes) : IrEncoder.timerOff(minutes, target),
        label,
        new JSONObject().put("label", label),
        true);
  }

  JSONObject last() {
    return db.optJSONObject(sim() ? "fake" : "real");
  }

  synchronized JSONObject state() throws JSONException {
    return new JSONObject()
        .put("revision", rev())
        .put("sim", sim())
        .put("protocol", protocol().name())
        .put("enabled", enabled())
        .put("canTimeOff", timerTarget() != null)
        .put("last", last())
        .put("feature", db.optJSONObject(sim() ? "fakeKey" : "realKey"));
  }

  synchronized int transmit(AcState s) throws JSONException {
    return emit(protocol().encode(s), s.label(), s.json(), false);
  }

  synchronized int feature(Feature key, boolean on) throws JSONException {
    if (protocol() != IrEncoder.COOLIX) return 422;
    String label = key.label + (on ? " 开" : " 关");
    return emit(key.encode(on), label, new JSONObject().put("label", label), true);
  }

  private int emit(IrFrame f, String text, JSONObject record, boolean feature)
      throws JSONException {
    long start = System.nanoTime();
    String label = (sim() ? "模拟 " : "红外 ") + protocol() + " · " + text;
    try {
      (sim() ? fake : real).send(f);
    } catch (RuntimeException e) {
      result = label + " 失败 " + e + " · " + elapsed(start);
      return 503;
    }
    result = label + " 调用完成 · " + elapsed(start) + " · 波形 " + f.total + " μs";
    db.put(
        (sim() ? "fake" : "real") + (feature ? "Key" : ""),
        record.put("time", System.currentTimeMillis()).put("protocol", protocol().name()));
    save();
    return 200;
  }

  String elapsed(long start) {
    return (System.nanoTime() - start) / 1000000 + " ms";
  }

  synchronized int api(String path, String token, JSONObject input, JSONObject out)
      throws JSONException {
    JSONObject devices = clients();
    if (path.equals("/api/pair")) {
      long now = System.nanoTime();
      if (code.isEmpty() || now >= until || attempts <= 0 || now < nextAttempt) return 429;
      if (!code.equals(input.opt("code"))) {
        attempts--;
        nextAttempt = now + 1000000000;
        return 403;
      }
      code = "";
      String key = UUID.randomUUID().toString() + UUID.randomUUID();
      String name = "浏览器 " + UUID.randomUUID().toString().substring(0, 6);
      db.put("clients", devices.put(key, name));
      persist.accept(db.toString());
      out.put("token", key).put("name", name);
      return 200;
    }
    if (!devices.has(token)) return 401;
    if (path.equals("/api/state")) {
      out.put("state", state()).put("name", devices.getString(token));
      return 200;
    }
    if (!path.equals("/api/send")) return 404;
    if (!enabled()) return 403;
    String id = input.optString("requestId", "");
    if (!id.matches("[a-zA-Z0-9-]{8,80}")
        || !(input.opt("requestId") instanceof String)
        || !(input.opt("baseRevision") instanceof Integer
            || input.opt("baseRevision") instanceof Long)) return 422;
    String action = input.optString("action", "apply");
    AcState target = null;
    Feature key = null;
    try {
      switch (action) {
        case "apply":
          if (input.length() != 6) return 422;
          target = AcState.parse(input);
          break;
        case "timer":
          if (input.length() != 6
              || protocol() != IrEncoder.COOLIX
              || !(input.opt("on") instanceof Boolean)
              || !(input.opt("minutes") instanceof Integer)
              || !(input.opt("tempC") instanceof Integer)
              || input.getInt("tempC") < 17
              || input.getInt("tempC") > 30
              || !IrEncoder.supportsTimer(input.getBoolean("on"), input.getInt("minutes")))
            return 422;
          break;
        case "feature":
          if (input.length() != 5
              || protocol() != IrEncoder.COOLIX
              || !(input.opt("on") instanceof Boolean)) return 422;
          key = Feature.valueOf(input.optString("key", ""));
          break;
        default:
          return 422;
      }
    } catch (IllegalArgumentException e) {
      return 422;
    }
    if (input.getLong("baseRevision") != rev() || seen.containsKey(token + id)) return 409;
    seen.put(token + id, true);
    if (seen.size() > 1024) seen.remove(seen.keySet().iterator().next());
    switch (action) {
      case "timer":
        return timer(input.getBoolean("on"), input.getInt("minutes"), input.getInt("tempC"));
      case "feature":
        return feature(key, input.getBoolean("on"));
      default:
        return transmit(target);
    }
  }
}

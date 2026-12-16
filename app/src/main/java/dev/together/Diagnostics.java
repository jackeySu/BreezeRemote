package dev.together;

import java.text.SimpleDateFormat;
import java.util.*;
import org.json.*;

// Only aggregate times and allowlisted labels. Never retain raw requests or credentials.
class Diagnostics {
  final JSONObject records;
  private long lastFlush;

  Diagnostics(String saved) {
    JSONObject parsed;
    try {
      parsed = new JSONObject(saved);
    } catch (JSONException invalid) {
      parsed = new JSONObject();
    }
    records = parsed;
  }

  void persist(String json) {}

  synchronized void save() {
    lastFlush = System.currentTimeMillis();
    persist(records.toString());
  }

  static String stamp(long ms) {
    return ms <= 0
        ? "暂无"
        : new SimpleDateFormat("MM-dd HH:mm:ss", Locale.CHINA).format(new Date(ms));
  }

  static String duration(long ms) {
    long seconds = Math.max(ms, 0) / 1000;
    return String.format(
        Locale.CHINA, "%d 小时 %02d 分 %02d 秒", seconds / 3600, seconds / 60 % 60, seconds % 60);
  }

  synchronized void started(String source) throws JSONException {
    if (!source.equals("手动启动")) records.put("recoveries", records.optInt("recoveries") + 1);
    records.put("source", source).put("start", System.currentTimeMillis());
    event(source);
  }

  synchronized void event(String label) throws JSONException {
    JSONArray events = records.optJSONArray("events");
    if (events == null) events = new JSONArray();
    while (events.length() >= 12) events.remove(0);
    events.put(stamp(System.currentTimeMillis()) + "  " + label);
    records.put("events", events);
    save();
  }

  String powerContext() {
    return "";
  }

  synchronized void request(boolean domain, String path, int status) throws JSONException {
    long now = System.currentTimeMillis();
    long prev = records.optLong("last");
    String via = domain ? "域名" : "IP";
    String what =
        path.equals("/")
            ? "首页"
            : path.equals("/api/send") ? "控制" : path.equals("/api/pair") ? "配对" : "状态";
    String entry = stamp(now) + "  " + via + " · " + what + " · " + status;
    records.put("last", now).put("request", entry);
    if (status == 200) records.put(domain ? "domain" : "ip", now);
    if (path.equals("/api/send")) records.put("command", entry);
    if (status >= 400) records.put("error", entry);
    boolean first = prev > 0 && now - prev >= 60000;
    if (first)
      records.put("afterGap", entry + "\n间隔 " + duration(now - prev) + " · " + powerContext());
    // Avoid writing preferences on every 3-second state poll.
    if (first || now - lastFlush >= 60000 || !path.equals("/api/state") || now < lastFlush) save();
  }

  synchronized JSONObject snapshot() throws JSONException {
    StringBuilder log = new StringBuilder();
    JSONArray entries = records.optJSONArray("events");
    if (entries != null)
      for (int i = entries.length() - 1; i >= 0; i--) {
        if (log.length() > 0) log.append('\n');
        log.append(entries.getString(i));
      }
    return new JSONObject()
        .put("time", stamp(System.currentTimeMillis()))
        .put(
            "requests",
            "最近请求  "
                + records.optString("request", "暂无")
                + "\n域名成功  "
                + stamp(records.optLong("domain"))
                + "\nIP 成功  "
                + stamp(records.optLong("ip"))
                + "\n网页控制  "
                + records.optString("command", "暂无")
                + "\n接口错误  "
                + records.optString("error", "暂无")
                + "\n\n静置至少 1 分钟后的首次请求\n"
                + records.optString("afterGap", "暂无"))
        .put(
            "history",
            "上次启动  "
                + stamp(records.optLong("start"))
                + " · "
                + records.optString("source", "暂无")
                + "\n自动恢复  "
                + records.optInt("recoveries")
                + " 次\n"
                + log);
  }
}

package dev.together;

import android.app.*;
import android.content.*;
import android.os.*;
import android.os.Process;
import java.util.List;
import org.json.*;

final class RuntimeMonitor extends Diagnostics {
  private final SharedPreferences store;
  private final PowerManager power;
  private final BatteryManager battery;
  private final ActivityManager activity;
  private final SharedPreferences settings;
  private final String packageName;
  private long since;
  private volatile String exit = "读取中";
  volatile Lan http;
  private volatile String address = "等待 Wi-Fi";

  RuntimeMonitor(Context app) {
    super(app.getSharedPreferences("diagnostics", 0).getString("log", "{}"));
    activity = app.getSystemService(ActivityManager.class);
    settings = Bridge.prefs(app);
    packageName = app.getPackageName();
    store = app.getSharedPreferences("diagnostics", 0);
    power = app.getSystemService(PowerManager.class);
    battery = app.getSystemService(BatteryManager.class);
    if (Build.VERSION.SDK_INT >= 30) new Thread(this::readExit, "last-exit").start();
    else exit = "系统版本不支持";
  }

  @android.annotation.TargetApi(30)
  private void readExit() {
    try {
      List<ApplicationExitInfo> exits = activity.getHistoricalProcessExitReasons(null, 0, 5);
      for (ApplicationExitInfo info : exits) {
        if (!packageName.equals(info.getProcessName())) continue;
        String why;
        switch (info.getReason()) {
          case ApplicationExitInfo.REASON_LOW_MEMORY:
            why = "低内存";
            break;
          case ApplicationExitInfo.REASON_ANR:
            why = "应用无响应";
            break;
          case ApplicationExitInfo.REASON_CRASH:
            why = "应用崩溃";
            break;
          case ApplicationExitInfo.REASON_CRASH_NATIVE:
            why = "原生崩溃";
            break;
          case ApplicationExitInfo.REASON_USER_REQUESTED:
            why = "用户请求停止";
            break;
          case ApplicationExitInfo.REASON_SIGNALED:
            why = "进程信号 " + info.getStatus();
            break;
          case ApplicationExitInfo.REASON_EXIT_SELF:
            why = "自行退出";
            break;
          default:
            why = "系统原因码 " + info.getReason();
        }
        exit = stamp(info.getTimestamp()) + " · " + why;
        return;
      }
      exit = "系统暂无记录";
    } catch (RuntimeException e) {
      exit = "系统未提供";
    }
  }

  @Override
  void persist(String json) {
    store.edit().putString("log", json).apply();
  }

  synchronized void serviceStart(Intent i) {
    since = SystemClock.elapsedRealtime();
    try {
      started(
          i == null
              ? "系统重建"
              : Intent.ACTION_BOOT_COMPLETED.equals(i.getAction()) ? "开机恢复" : "手动启动");
    } catch (JSONException ignored) {
    }
  }

  void record(String label) {
    try {
      event(label);
    } catch (JSONException ignored) {
    }
  }

  void network(String ip, Lan server) {
    http = server;
    address = ip;
    record(server == null ? ip : "Wi-Fi 已绑定 · HTTP 开始监听");
  }

  @Override
  String powerContext() {
    return (power.isInteractive() ? "亮屏" : "息屏")
        + " · "
        + (power.isDeviceIdleMode() ? "深度休眠" : "非深度休眠");
  }

  @Override
  synchronized JSONObject snapshot() throws JSONException {
    Lan socket = http;
    Mdns mdns = Bridge.mdns;
    boolean live = socket != null && socket.listening();
    long now = SystemClock.elapsedRealtime();
    String local = mdns == null ? "未启动" : mdns.status();
    if (local.startsWith("http://")) local = "已发布 ac.local";
    return super.snapshot()
        .put(
            "service",
            "进程  PID "
                + Process.myPid()
                + " · "
                + duration(now - Process.getStartElapsedRealtime())
                + "\n前台服务  "
                + (Bridge.running ? "运行 " + duration(now - since) : "未运行")
                + "\nWi-Fi  "
                + (Bridge.running ? address : "服务未监听")
                + "\nHTTP  "
                + (live ? "监听中 · " + socket.host : socket == null ? "未监听" : "监听已中断")
                + "\nmDNS  "
                + local
                + "\n组播锁  "
                + (mdns != null && mdns.lockHeld() ? "持有" : "未持有"))
        .put(
            "power",
            powerContext()
                + "\n电池  "
                + battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                + "% · "
                + (battery.isCharging() ? "充电中" : "未充电")
                + "\n电池优化  "
                + (power.isIgnoringBatteryOptimizations(packageName) ? "已豁免" : "未豁免")
                + "\nCPU 唤醒锁  本应用未申请"
                + "\n开机恢复  "
                + (settings.getBoolean("boot", false) ? "已启用" : "未启用"))
        .put("exit", exit);
  }
}

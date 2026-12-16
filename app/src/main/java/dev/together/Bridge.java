package dev.together;

import android.app.*;
import android.content.*;
import android.net.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

public class Bridge extends Service {
  static volatile String url = "", status = "已停止";
  static volatile boolean running;
  static Control control;
  static AndroidIr ir;
  static RuntimeMonitor monitor;

  static SharedPreferences prefs(Context c) {
    return c.getSharedPreferences("bridge", 0);
  }

  static synchronized Control get(Context c) {
    if (control == null)
      try {
        Context app = c.getApplicationContext();
        SharedPreferences p = prefs(app);
        monitor = new RuntimeMonitor(app);
        ir = new AndroidIr(app);
        control =
            new Control(
                new JSONObject(p.getString("state", "{}")),
                v -> p.edit().putString("state", v).apply(),
                ir);
      } catch (JSONException e) {
        throw new IllegalStateException(e);
      }
    return control;
  }

  Lan lan;
  Network bound;
  static volatile Mdns mdns;
  byte[] html;
  ConnectivityManager cm;
  Map<Network, InetAddress> ips = new LinkedHashMap<>();
  final ConnectivityManager.NetworkCallback callback =
      new ConnectivityManager.NetworkCallback() {
        public void onLinkPropertiesChanged(Network n, LinkProperties p) {
          InetAddress ip = null;
          for (LinkAddress a : p.getLinkAddresses())
            if (a.getAddress() instanceof Inet4Address && a.getAddress().isSiteLocalAddress()) {
              ip = a.getAddress();
              break;
            }
          update(n, ip);
        }

        public void onLost(Network n) {
          update(n, null);
        }
      };

  synchronized void update(Network n, InetAddress ip) {
    if (!running || closed) return;
    if (ip == null) ips.remove(n);
    else ips.put(n, ip);
    Network selected = ips.isEmpty() ? null : ips.keySet().iterator().next();
    InetAddress next = ips.get(selected);
    if (lan != null
        && bound.equals(selected)
        && lan.server.getInetAddress().equals(next)
        && !lan.server.isClosed()) return;
    disconnect();
    status = "等待 Wi-Fi 私有 IPv4 地址";
    if (next == null) monitor.network("等待 Wi-Fi 私有 IPv4", null);
    if (next != null)
      try {
        lan = new Lan(next, Lan.PORT, get(this), html, monitor);
        monitor.network(next.getHostAddress(), lan);
        bound = selected;
        mdns = new Mdns(this, next);
        url = "http://" + lan.host + "/";
        status = "运行中 · 仅限可信家庭网络";
      } catch (IOException e) {
        monitor.network("HTTP 绑定失败", null);
        status = "监听失败，请重启服务 " + e;
      }
  }

  void disconnect() {
    url = "";
    if (monitor != null) monitor.http = null;
    bound = null;
    if (mdns != null) mdns.close();
    mdns = null;
    if (lan != null) lan.close();
    lan = null;
  }

  boolean closed, registered;

  public int onStartCommand(Intent i, int flags, int id) {
    if (i != null && "stop".equals(i.getAction())) {
      prefs(this).edit().putBoolean("active", false).apply();
      stopSelf();
      return START_NOT_STICKY;
    }
    if (running) return START_STICKY;
    NotificationManager nm = getSystemService(NotificationManager.class);
    nm.createNotificationChannel(
        new NotificationChannel("lan", "局域网服务", NotificationManager.IMPORTANCE_LOW));
    PendingIntent stop =
        PendingIntent.getService(
            this,
            1,
            new Intent(this, Bridge.class).setAction("stop"),
            PendingIntent.FLAG_IMMUTABLE);
    startForeground(
        12,
        new Notification.Builder(this, "lan")
            .setContentTitle(getString(R.string.app_name))
            .setContentText("局域网遥控服务已启动")
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
            .addAction(android.R.drawable.ic_delete, "停止", stop)
            .build());
    try (InputStream in = getAssets().open("index.html")) {
      ByteArrayOutputStream bytes = new ByteArrayOutputStream();
      byte[] buf = new byte[4096];
      int count;
      while ((count = in.read(buf)) != -1) bytes.write(buf, 0, count);
      html = bytes.toByteArray();
      get(this);
      cm = getSystemService(ConnectivityManager.class);
      running = true;
      status = "等待 Wi-Fi";
      cm.registerNetworkCallback(
          new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(),
          callback);
      registered = true;
      monitor.serviceStart(i);
      prefs(this).edit().putBoolean("active", true).apply();
      return START_STICKY;
    } catch (Exception e) {
      running = false;
      status = "启动失败 " + e;
      stopSelf();
      return START_NOT_STICKY;
    }
  }

  public synchronized void onDestroy() {
    closed = true;
    if (registered) cm.unregisterNetworkCallback(callback);
    disconnect();
    if (running) {
      status = "已停止";
      monitor.record("服务停止");
    }
    running = false;
    if (control != null) control.code = "";
    super.onDestroy();
  }

  public android.os.IBinder onBind(Intent i) {
    return null;
  }
}

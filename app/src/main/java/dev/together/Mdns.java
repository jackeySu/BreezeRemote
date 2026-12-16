package dev.together;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.util.Log;
import java.io.IOException;
import java.net.InetAddress;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.jmdns.JmDNS;
import javax.jmdns.impl.JmDNSImpl;

final class Mdns implements AutoCloseable {
  // Order goodbye and re-registration even across rapid service restarts.
  private static final ExecutorService worker =
      Executors.newSingleThreadExecutor(r -> new Thread(r, "wifi-mdns"));
  private final long started = System.nanoTime();
  private volatile WifiManager.MulticastLock lock;

  boolean lockHeld() {
    WifiManager.MulticastLock active = lock;
    return active != null && active.isHeld();
  }

  private volatile JmDNS dns;
  private volatile boolean closed, failed;

  Mdns(Context context, InetAddress ip) {
    Context app = context.getApplicationContext();
    worker.execute(
        () -> {
          if (closed) return;
          try {
            WifiManager wifi = app.getSystemService(WifiManager.class);
            lock = wifi.createMulticastLock("LanMdns:multicast");
            lock.setReferenceCounted(false);
            lock.acquire();
            // JmDNS reads this process property once, when DNSConstants is initialized.
            // Limit stale records after abrupt Wi-Fi loss, when goodbye cannot be delivered.
            System.setProperty("net.dns.ttl", "120");
            // Give the address a name up front to avoid a blocking reverse DNS lookup.
            dns = JmDNS.create(InetAddress.getByAddress(Lan.LABEL, ip.getAddress()), Lan.LABEL);
          } catch (IOException | RuntimeException | LinkageError e) {
            failed = true;
            Log.w("LanMdns", "mDNS unavailable", e);
            release();
          }
        });
  }

  String status() {
    JmDNS current = dns;
    if (failed) return "mDNS 不可用，请用 IP 或二维码";
    boolean slow = System.nanoTime() - started > 15000000000L;
    if (closed || current == null) return slow ? "mDNS 尚未就绪，请用 IP 或二维码" : "正在启动 mDNS…";
    if (!(Lan.DOMAIN + ".").equalsIgnoreCase(current.getHostName()))
      return "ac.local 名称冲突，请用 IP 或二维码";
    if (current instanceof JmDNSImpl && !((JmDNSImpl) current).isAnnounced())
      return slow ? "mDNS 尚未就绪，请用 IP 或二维码" : "正在发布 ac.local…";
    return "http://" + Lan.DOMAIN + ":" + Lan.PORT + "/";
  }

  private void release() {
    try {
      if (dns != null) dns.close();
    } catch (IOException | RuntimeException e) {
      Log.w("LanMdns", "mDNS shutdown", e);
    } finally {
      dns = null;
      if (lock != null && lock.isHeld()) lock.release();
      lock = null;
    }
  }

  public void close() {
    closed = true;
    worker.execute(this::release);
  }
}

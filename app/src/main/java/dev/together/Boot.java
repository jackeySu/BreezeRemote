package dev.together;

import android.content.*;

public class Boot extends BroadcastReceiver {
  public void onReceive(Context c, Intent i) {
    SharedPreferences p = Bridge.prefs(c);
    if (Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())
        && p.getBoolean("boot", false)
        && p.getBoolean("active", false))
      try {
        c.startForegroundService(
            new Intent(c, Bridge.class).setAction(Intent.ACTION_BOOT_COMPLETED));
      } catch (RuntimeException e) {
        Bridge.status = "请手动启动 " + e;
      }
  }
}

package dev.together;

import android.content.*;
import android.content.pm.PackageManager;
import android.hardware.ConsumerIrManager;
import android.os.Build;

class AndroidIr implements IrTransmitter {
  final ConsumerIrManager manager;
  final String report;
  boolean ready;

  AndroidIr(Context c) {
    ConsumerIrManager m = null;
    StringBuilder b =
        new StringBuilder(
            Build.MANUFACTURER
                + " "
                + Build.MODEL
                + " · Android "
                + Build.VERSION.RELEASE
                + " / API "
                + Build.VERSION.SDK_INT
                + "\nfeature="
                + c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_CONSUMER_IR));
    try {
      m = c.getSystemService(ConsumerIrManager.class);
      b.append("  manager=" + (m != null));
      if (m != null) {
        ready = m.hasIrEmitter();
        b.append("  emitter=" + ready);
        ConsumerIrManager.CarrierFrequencyRange[] ranges = m.getCarrierFrequencies();
        if (ranges == null || ranges.length == 0)
          b.append("\n38 kHz 未报告 (" + (ranges == null ? "null" : "空") + ")");
        else {
          boolean ok = false;
          for (ConsumerIrManager.CarrierFrequencyRange r : ranges) {
            b.append("\n" + r.getMinFrequency() + "–" + r.getMaxFrequency() + " Hz");
            ok |= r.getMinFrequency() <= 38000 && r.getMaxFrequency() >= 38000;
          }
          b.append(ok ? " · 支持 38 kHz" : " · 不支持 38 kHz");
          ready &= ok;
        }
      }
    } catch (RuntimeException e) {
      b.append("\n检测异常 " + e);
    }
    manager = m;
    report = b.toString();
  }

  public void send(IrFrame f) {
    if (!ready) throw new IllegalStateException("红外不可用");
    manager.transmit(f.hz, f.pattern);
  }
}

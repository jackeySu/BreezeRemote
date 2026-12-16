package dev.together;

import android.app.*;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.qrcode.QRCodeWriter;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

public class MainActivity extends Activity {
  Control c;
  LinearLayout root, box, devices;
  TextView mode, reading, output, link, code;
  Button sim, protocol, confirm, start;
  ImageView qr;
  int temp = 26, climate, speed;
  Button modeButton, fanButton;
  LinearLayout extras, temperatures;
  TextView history;
  String synced = "";
  boolean dirty;

  void syncTarget() {
    JSONObject last = c.last();
    String id = c.sim() + ":" + String.valueOf(last);
    if (id.equals(synced)) return;
    synced = id;
    if (last != null) {
      temp = last.optInt("tempC", 26);
      climate = Math.max(0, AcState.MODES.indexOf(last.optString("mode", "cool")));
      speed = Math.max(0, AcState.FANS.indexOf(last.optString("fan", "auto")));
    } else {
      temp = 26;
      climate = 0;
      speed = 0;
    }
  }

  void choose(boolean isMode) {
    new AlertDialog.Builder(this)
        .setTitle(isMode ? "选择模式" : "选择风速")
        .setItems(
            isMode ? AcState.MODE_NAMES : AcState.FAN_NAMES,
            (d, i) -> {
              if (isMode) {
                climate = i;
                if (i == 1 || i == 2) speed = 0;
              } else speed = i;
              dirty = true;
              refresh();
            })
        .show();
  }

  void pickTime(boolean on) {
    List<String> options = new ArrayList<>();
    List<Integer> times = new ArrayList<>();
    for (int m = 30; m <= 1440; m += 30)
      if (IrEncoder.supportsTimer(on, m)) {
        options.add(m + " 分钟后" + (on ? "开机" : "关机"));
        times.add(m);
      }
    final long revision;
    final AcState last;
    synchronized (c) {
      revision = c.rev();
      last = c.timerTarget();
    }
    if (!on && (dirty || last == null)) {
      Toast.makeText(this, "请先用 COOLIX 开机并应用目标设置", Toast.LENGTH_LONG).show();
      return;
    }
    int target = on ? temp : last.temp;
    new AlertDialog.Builder(this)
        .setTitle(on ? "选择后发送定时开机码 · 待实测" : "定时关机 · " + last.label())
        .setItems(
            options.toArray(new String[0]),
            (d, i) ->
                execute(
                    () -> {
                      if (c.rev() != revision) {
                        c.result = "设置已变，请重新选择定时";
                        return 409;
                      }
                      return c.timer(on, times.get(i), target);
                    }))
        .show();
  }

  String shown = "", known = "";
  Handler timer = new Handler(Looper.getMainLooper());
  static final ExecutorService worker = Executors.newSingleThreadExecutor();

  int px(int n) {
    return Math.round(n * getResources().getDisplayMetrics().density);
  }

  void card(String heading) {
    box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(px(16), px(12), px(16), px(14));
    GradientDrawable bg = new GradientDrawable();
    bg.setColor(Color.WHITE);
    bg.setCornerRadius(px(18));
    box.setBackground(bg);
    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
    p.topMargin = px(14);
    root.addView(box, p);
    text(heading, 19).setTypeface(Typeface.DEFAULT_BOLD);
  }

  TextView text(String s, int size) {
    TextView v = new TextView(this);
    v.setTextSize(size);
    v.setTextColor(0xff153b43);
    v.setText(s);
    v.setPadding(0, px(5), 0, px(5));
    box.addView(v);
    return v;
  }

  LinearLayout row() {
    LinearLayout r = new LinearLayout(this);
    box.addView(r);
    return r;
  }

  Button button(LinearLayout parent, String title, Runnable action) {
    Button b = new Button(this);
    b.setAllCaps(false);
    b.setText(title);
    b.setTextColor(Color.WHITE);
    b.setTextSize(14);
    b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xff08695f));
    b.setOnClickListener(v -> action.run());
    if (parent == box || parent == devices) parent.addView(b);
    else parent.addView(b, new LinearLayout.LayoutParams(0, -2, 1));
    return b;
  }

  void refresh() {
    synchronized (c) {
      mode.setText(c.sim() ? "模拟模式 · 不发射红外" : "真实红外 · 网页" + (c.enabled() ? "已授权" : "已锁定"));
      mode.setTextColor(c.sim() ? 0xff08695f : 0xffb34417);
      protocol.setText(getString(R.string.protocol, c.protocol().name()));
      sim.setText(c.sim() ? "切换到真实" : "切换到模拟");
      confirm.setVisibility(c.sim() ? View.GONE : View.VISIBLE);
      confirm.setText(c.enabled() ? "锁定网页发射" : "确认实测通过，允许网页发射");
      if (!dirty) syncTarget();
      modeButton.setText(AcState.MODE_NAMES[climate] + " ▾");
      fanButton.setText(AcState.FAN_NAMES[speed] + " ▾");
      fanButton.setEnabled(climate != 1 && climate != 2);
      temperatures.setVisibility(climate == 4 ? View.GONE : View.VISIBLE);
      reading.setText(climate == 4 ? "送风" : getString(R.string.temperature, temp));
      extras.setVisibility(c.protocol() == IrEncoder.COOLIX ? View.VISIBLE : View.GONE);
    }
  }

  void config(boolean fake, IrEncoder ir, boolean verified) {
    try {
      c.configure(fake, ir, verified);
      dirty = false;
      synced = "";
      refresh();
    } catch (Exception e) {
      output.setText(e.toString());
    }
  }

  void send(boolean on) {
    AcState s = new AcState(on, temp, climate, speed);
    dirty = false;
    execute(() -> c.transmit(s));
  }

  interface Command {
    int send() throws JSONException;
  }

  void execute(Command command) {
    long rev;
    synchronized (c) {
      rev = c.rev();
    }
    worker.execute(
        () -> {
          synchronized (c) {
            if (c.rev() != rev) {
              c.result = "状态已变，请核对后重试";
              return;
            }
            try {
              if (command.send() == 422) c.result = "当前协议不支持此功能";
            } catch (Exception e) {
              c.result = e.toString();
            }
          }
        });
  }

  protected void onCreate(Bundle b) {
    super.onCreate(b);
    c = Bridge.get(this);
    ScrollView scroll = new ScrollView(this);
    root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(px(16), px(18), px(16), px(32));
    scroll.addView(root);
    scroll.setBackgroundColor(0xffeaf3f1);
    setContentView(scroll);
    box = root;
    text(getString(R.string.app_name), 27).setTypeface(Typeface.DEFAULT_BOLD);
    mode = text("", 17);
    button(box, "运行状态诊断", this::toggleDiagnostics);
    LinearLayout original = box;
    card("运行状态诊断");
    diagnostics = box;
    diagnostics.setVisibility(View.GONE);
    diagTime = text("", 13);
    for (int i = 0; i < sections.length; i++) {
      text(sections[i], 16).setTypeface(Typeface.DEFAULT_BOLD);
      sectionText[i] = text("", 14);
      sectionText[i].setTextIsSelectable(true);
    }
    text("本机已发布不保证其他设备能解析。测试静置前请关闭所有遥控网页。恢复次数只统计系统重建和开机恢复。", 13);
    button(box, "收起诊断", this::toggleDiagnostics);
    box = original;
    card("01    空调控制");
    text(Bridge.ir.report, 14).setTextIsSelectable(true);
    LinearLayout r = row();
    protocol =
        button(
            r,
            "",
            () ->
                config(
                    c.sim(),
                    c.protocol() == IrEncoder.MIDEA ? IrEncoder.COOLIX : IrEncoder.MIDEA,
                    false));
    sim = button(r, "", () -> config(!c.sim(), c.protocol(), false));
    sim.setEnabled(Bridge.ir.ready || !c.sim());
    r = row();
    modeButton = button(r, "", () -> choose(true));
    fanButton = button(r, "", () -> choose(false));
    text("自动、除湿固定自动风 · 送风不设温度", 13);
    reading = text("", 34);
    reading.setGravity(Gravity.CENTER);
    temperatures = r = row();
    button(
        r,
        "− 1℃",
        () -> {
          dirty = true;
          temp = Math.max(17, temp - 1);
          refresh();
        });
    button(
        r,
        "＋ 1℃",
        () -> {
          dirty = true;
          temp = Math.min(30, temp + 1);
          refresh();
        });
    r = row();
    button(r, "开机并应用", () -> send(true));
    button(r, "关机", () -> send(false));
    output = text("", 14);
    output.setTextIsSelectable(true);
    confirm =
        button(
            box,
            "",
            () -> {
              if (c.enabled()) config(false, c.protocol(), false);
              else
                new AlertDialog.Builder(this)
                    .setMessage("已观察到 " + c.protocol() + " 制冷、温度变化和关机均正确？配对的浏览器将能实际控制空调。")
                    .setPositiveButton("已验证", (d, w) -> config(false, c.protocol(), true))
                    .setNegativeButton("取消", null)
                    .show();
            });
    history = text("", 13);
    LinearLayout parent = box;
    extras = new LinearLayout(this);
    extras.setOrientation(LinearLayout.VERTICAL);
    parent.addView(extras);
    box = extras;
    text("独立按键 · 点击即发 · 待实测", 17).setTypeface(Typeface.DEFAULT_BOLD);
    text("ECO 适用关机或制冷；防直吹适用制冷、除湿或送风。左右风请手动调节导风连杆。", 13);
    for (Feature key : Feature.values()) {
      r = row();
      button(r, key.label + " 开", () -> execute(() -> c.feature(key, true)));
      button(r, key.label + " 关", () -> execute(() -> c.feature(key, false)));
    }
    text("空调定时 · 实验功能", 17).setTypeface(Typeface.DEFAULT_BOLD);
    text("定时关机沿用上次已发送的模式、温度和风档。防直吹等可能重置。定时开机为固定样本。取消请长按原遥控器定时键 2 秒。", 13);
    r = row();
    button(r, "定时开机", () -> pickTime(true));
    button(r, "定时关机", () -> pickTime(false));
    box = parent;
    card("02    家庭网络");
    text("HTTP 明文传输 · 仅在可信 Wi-Fi 启用", 14);
    start =
        button(
            box,
            "",
            () -> {
              Intent i = new Intent(this, Bridge.class);
              if (Bridge.running) {
                Bridge.prefs(this).edit().putBoolean("active", false).apply();
                stopService(i);
              } else {
                if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                        != android.content.pm.PackageManager.PERMISSION_GRANTED)
                  requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 3);
                startForegroundService(i);
              }
            });
    CheckBox boot = new CheckBox(this);
    boot.setText("重启并解锁后尝试恢复运行中的服务");
    boot.setChecked(Bridge.prefs(this).getBoolean("boot", false));
    boot.setOnCheckedChangeListener(
        (v, x) -> Bridge.prefs(this).edit().putBoolean("boot", x).apply());
    box.addView(boot);
    link = text("", 16);
    link.setTextIsSelectable(true);
    qr = new ImageView(this);
    box.addView(qr);
    button(
        box,
        "生成一次性配对码",
        () -> {
          if (!Bridge.url.isEmpty()) c.pairWindow();
          else Toast.makeText(this, "请先启动并连接 Wi-Fi", Toast.LENGTH_SHORT).show();
        });
    code = text("", 18);
    devices = new LinearLayout(this);
    devices.setOrientation(LinearLayout.VERTICAL);
    box.addView(devices);
    refresh();
  }

  LinearLayout diagnostics;
  TextView diagTime;
  final String[] sections = {"服务与网络", "电源与休眠", "网页访问", "上次进程退出", "服务记录"};
  final String[] fields = {"service", "power", "requests", "exit", "history"};
  final TextView[] sectionText = new TextView[fields.length];
  long nextDiagnostic;

  void toggleDiagnostics() {
    diagnostics.setVisibility(
        diagnostics.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    nextDiagnostic = 0;
    updateDiagnostics();
  }

  void updateDiagnostics() {
    if (diagnostics.getVisibility() != View.VISIBLE
        || SystemClock.elapsedRealtime() < nextDiagnostic) return;
    nextDiagnostic = SystemClock.elapsedRealtime() + 2000;
    try {
      JSONObject data = Bridge.monitor.snapshot();
      diagTime.setText(data.getString("time"));
      for (int i = 0; i < fields.length; i++) {
        String value = data.optString(fields[i], "暂无");
        if (!value.contentEquals(sectionText[i].getText())) sectionText[i].setText(value);
      }
    } catch (Exception e) {
      diagTime.setText("暂时无法读取诊断信息");
    }
  }

  void tick() {
    updateDiagnostics();
    String url = Bridge.url;
    start.setText(Bridge.running ? "停止局域网服务" : "启动局域网服务");
    Mdns mdns = Bridge.mdns;
    String info = Bridge.status;
    if (!url.isEmpty())
      info += "\n" + (mdns == null ? "" : mdns.status()) + "\nIP 直连 · 扫码访问\n" + url;
    if (!info.contentEquals(link.getText())) link.setText(info);
    if (!shown.equals(url)) {
      shown = url;
      qr.setImageBitmap(null);
      if (!url.isEmpty())
        try {
          int size = px(180);
          var matrix = new QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, size, size);
          Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
          for (int x = 0; x < size; x++)
            for (int y = 0; y < size; y++)
              bitmap.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
          qr.setImageBitmap(bitmap);
        } catch (Exception ignored) {
        }
    }
    if (!c.result.contentEquals(output.getText())) output.setText(c.result);
    synchronized (c) {
      if (!dirty && !synced.equals(c.sim() + ":" + String.valueOf(c.last()))) refresh();
      JSONObject last = c.last(), key = c.db.optJSONObject(c.sim() ? "fakeKey" : "realKey");
      String desc =
          last == null
              ? "暂无记录"
              : "上次目标 · "
                  + last.optString(
                      "label",
                      last.optBoolean("power") ? "制冷 " + last.optInt("tempC") + "℃" : "关机");
      if (key != null)
        desc +=
            "\n上次独立指令 · "
                + key.optString("label")
                + " · "
                + new java.text.SimpleDateFormat("HH:mm:ss", Locale.CHINA)
                    .format(new Date(key.optLong("time")));
      if (!desc.contentEquals(history.getText())) history.setText(desc);
      long left = (c.until - System.nanoTime()) / 1000000000;
      code.setText(
          !c.code.isEmpty() && left > 0 && c.attempts > 0
              ? c.code + "    ·    " + left + " 秒"
              : "已配对浏览器");
      JSONObject list = c.clients();
      if (!known.equals(list.toString())) {
        known = list.toString();
        devices.removeAllViews();
        for (Iterator<String> it = list.keys(); it.hasNext(); ) {
          String clientId = it.next();
          button(
              devices,
              "撤销 " + list.optString(clientId),
              () -> {
                try {
                  c.revoke(clientId);
                } catch (Exception ignored) {
                }
              });
        }
      }
    }
    timer.postDelayed(this::tick, 600);
  }

  protected void onResume() {
    super.onResume();
    refresh();
    tick();
  }

  protected void onPause() {
    timer.removeCallbacksAndMessages(null);
    super.onPause();
  }
}

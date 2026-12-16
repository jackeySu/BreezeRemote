package dev.together;

import java.util.*;
import org.json.*;

class AcState {
  static final List<String> MODES = Arrays.asList("cool", "dry", "auto", "heat", "fan");
  static final List<String> FANS = Arrays.asList("auto", "low", "medium", "high");
  static final String[] MODE_NAMES = {"制冷", "除湿", "自动", "制热", "送风"};
  static final String[] FAN_NAMES = {"自动风", "低风", "中风", "高风"};
  final boolean power;
  final int temp, mode, fan;

  AcState(boolean power, int temp) {
    this(power, temp, 0, 0);
  }

  AcState(boolean power, int temp, int mode, int fan) {
    if (temp < 17
        || temp > 30
        || mode < 0
        || mode >= MODES.size()
        || fan < 0
        || fan >= FANS.size()
        || ((mode == 1 || mode == 2) && fan != 0)) throw new IllegalArgumentException();
    this.power = power;
    this.temp = temp;
    this.mode = mode;
    this.fan = fan;
  }

  static AcState parse(JSONObject o) throws JSONException {
    if (!(o.opt("tempC") instanceof Integer) || !(o.opt("power") instanceof Boolean))
      throw new IllegalArgumentException();
    return new AcState(
        o.getBoolean("power"),
        o.getInt("tempC"),
        MODES.indexOf(o.opt("mode")),
        FANS.indexOf(o.opt("fan")));
  }

  String label() {
    return power
        ? MODE_NAMES[mode] + (mode == 4 ? "" : " " + temp + "℃") + " · " + FAN_NAMES[fan]
        : "关机";
  }

  JSONObject json() throws JSONException {
    return new JSONObject()
        .put("power", power)
        .put("tempC", temp)
        .put("mode", MODES.get(mode))
        .put("fan", FANS.get(fan))
        .put("label", label());
  }
}

// Independent Midea commands. Last two octets normalized to MSB-first wire order.
enum Feature {
  vertical("上下风", 0x04, 0x05),
  indirect("防直吹", 0x5b, 0x5c),
  eco("ECO", 0x24, 0x25);
  final String label;
  final int on, off;

  Feature(String label, int on, int off) {
    this.label = label;
    this.on = on;
    this.off = off;
  }

  IrFrame encode(boolean enable) {
    return IrEncoder.COOLIX.frame(new int[] {0xb9, 0xf5, enable ? on : off});
  }
}

class IrFrame {
  final int hz = 38000;
  final int[] pattern;

  IrFrame() {
    this(200);
  }

  IrFrame(int size) {
    pattern = new int[size];
  }

  int length, total;

  void pulse(int mark, int space) {
    if (mark <= 0 || space <= 0 || (total += mark + space) >= 2000000)
      throw new IllegalArgumentException();
    pattern[length++] = mark;
    pattern[length++] = space;
  }

  void octet(int b, int tick) {
    for (int mask = 128; mask != 0; mask >>= 1) pulse(tick, (b & mask) == 0 ? tick : 3 * tick);
  }
}

interface IrTransmitter {
  void send(IrFrame frame);
}

class Fake implements IrTransmitter {
  public void send(IrFrame f) {
    if (f.length != f.pattern.length) throw new IllegalStateException();
  }
}

enum IrEncoder {
  MIDEA,
  COOLIX;

  static int reverse(int b) {
    return Integer.reverse(b) >>> 24;
  }

  static int checksum(int... data) {
    int sum = 0;
    for (int i = 0; i < 5; i++) sum += reverse(data[i]);
    return reverse(-sum);
  }

  private static final int[] TEMP = {0, 1, 3, 2, 6, 7, 5, 4, 12, 13, 9, 8, 10, 11};

  int[] bytes(AcState s) {
    if (this == COOLIX) {
      if (!s.power) return new int[] {0xb2, 0x7b, 0xe0};
      int speed = (s.mode == 1 || s.mode == 2) ? 0 : new int[] {5, 4, 2, 1}[s.fan];
      int target = s.mode == 4 ? 0xe4 : (TEMP[s.temp - 17] << 4) | (s.mode << 2);
      return new int[] {0xb2, (speed << 5) | 31, target};
    }
    int[] data = {0xa1, (s.power ? 128 : 0) | (s.fan << 3) | s.mode, 64 + s.temp - 17, 255, 255, 0};
    data[5] = checksum(data);
    return data;
  }

  // COOLIX48: the last octet is timer data, not the inverse of octet five.
  // Two timer sections and one extension travel in one transmit() call.
  static boolean supportsTimer(boolean on, int minutes) {
    return minutes >= 30
        && minutes <= (on ? 60 : 1440)
        && minutes % (minutes <= 600 ? 30 : 60) == 0;
  }

  static IrFrame timerOn(int minutes) {
    if (!supportsTimer(true, minutes)) throw new IllegalArgumentException();
    return timerFrame(
        new int[] {0xb2, 0x4d, 0x5f, 0xa0, 3, minutes == 30 ? 1 : 3},
        new int[] {0xd5, 0x3c, 0, 0x10, 0, 0x21});
  }

  static IrFrame timerOff(int minutes, AcState target) {
    if (!supportsTimer(false, minutes) || !target.power) throw new IllegalArgumentException();
    // Timer bits only occupy B[4:0] and C[1:0]. Keep the actual COOLIX mode and fan bits.
    int[] base = COOLIX.bytes(target);
    int units = minutes / 15 - 1;
    int b = (base[1] & 0xe0) | (units & 31);
    int c = (base[2] & 0xfc) | (units >> 5);
    // Candidate 144-bit extension from public captures (#1787). The low bit
    // distinguishes dry/auto from fan/cool; manual levels use 40/60/100%.
    int speed =
        target.mode == 1 || target.mode == 2 ? 0x65 : new int[] {0x66, 40, 60, 100}[target.fan];
    int[] extension = {0xd5, speed, 0, 0, 0, (0xd5 + speed) & 255};
    return timerFrame(new int[] {0xb2, 0x4d, b, 255 - b, c, 255}, extension);
  }

  private static IrFrame timerFrame(int[] section, int[] extension) {
    IrFrame frame = new IrFrame(300);
    for (int i = 0; i < 3; i++) {
      frame.pulse(4692, 4416);
      for (int octet : i == 2 ? extension : section) frame.octet(octet, 552);
      frame.pulse(552, i == 2 ? 105244 : 5244);
    }
    return frame;
  }

  IrFrame encode(AcState s) {
    return frame(bytes(s));
  }

  IrFrame frame(int[] data) {
    IrFrame f = new IrFrame();
    for (int pass = 0; pass < 2; pass++) {
      int end = pass == 1 ? 100000 : 0;
      if (this == MIDEA) {
        f.pulse(4480, 4480);
        for (int b : data) f.octet(pass == 0 ? b : ~b, 560);
        f.pulse(560, 5600 + end);
      } else {
        f.pulse(4692, 4416);
        for (int b : data) {
          f.octet(b, 552);
          f.octet(~b, 552);
        }
        f.pulse(552, 5244 + end);
      }
    }
    return f;
  }
}

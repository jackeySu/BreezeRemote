package dev.together;

import static org.junit.Assert.*;

import org.junit.Test;

public class EncoderTest {
  int decode(IrFrame f, int pos, int tick) {
    int value = 0;
    for (int i = 0; i < 8; i++) {
      assertEquals(tick, f.pattern[pos++]);
      int gap = f.pattern[pos++];
      assertTrue(gap == tick || gap == 3 * tick);
      value = value * 2 + (gap == tick ? 0 : 1);
    }
    return value;
  }

  @Test
  public void vectors() {
    assertEquals(0x62, IrEncoder.checksum(0xa1, 0x82, 0x6f, 255, 255));
    IrFrame f = IrEncoder.COOLIX.encode(new AcState(false, 26));
    int p = 2;
    for (int b : new int[] {178, 77, 123, 132, 224, 31}) {
      assertEquals(b, decode(f, p, 552));
      p += 16;
    }
    assertArrayEquals(new int[] {178, 191, 208}, IrEncoder.COOLIX.bytes(new AcState(true, 26)));
  }

  @Test
  public void frames() {
    for (int t = 17; t <= 30; t++)
      for (boolean on : new boolean[] {true, false})
        for (IrEncoder e : IrEncoder.values()) {
          AcState s = new AcState(on, t);
          IrFrame f = e.encode(s);
          assertEquals(200, f.length);
          assertTrue(f.total < 2000000);
          assertEquals(38000, f.hz);
          int p = 2;
          for (int b : e.bytes(s)) {
            if (e == IrEncoder.MIDEA) {
              assertEquals(b, decode(f, p, 560));
              assertEquals(255 - b, decode(f, p + 100, 560));
              p += 16;
            } else {
              for (int offset : new int[] {0, 100}) {
                assertEquals(b, decode(f, p + offset, 552));
                assertEquals(255 - b, decode(f, p + offset + 16, 552));
              }
              p += 32;
            }
          }
        }
  }

  @Test
  public void bounds() {
    for (int t : new int[] {16, 31})
      assertThrows(IllegalArgumentException.class, () -> new AcState(true, t));
  }

  @Test
  public void modesAndFan() {
    int[] lowByte = {0x10, 0x14, 0x18, 0x1c, 0xe4};
    for (int mode = 0; mode < 5; mode++) {
      for (int fan = 0; fan < 4; fan++) {
        boolean locked = mode == 1 || mode == 2;
        if (locked && fan > 0) {
          int m = mode, v = fan;
          assertThrows(IllegalArgumentException.class, () -> new AcState(true, 18, m, v));
          continue;
        }
        int mid = locked ? 31 : new int[] {191, 159, 95, 63}[fan];
        assertArrayEquals(
            new int[] {178, mid, lowByte[mode]},
            IrEncoder.COOLIX.bytes(new AcState(true, 18, mode, fan)));
      }
    }
  }

  @Test
  public void keys() {
    int i = 0;
    for (Feature key : Feature.values()) {
      for (boolean on : new boolean[] {true, false}) {
        IrFrame f = key.encode(on);
        int b = new int[] {4, 5, 91, 92, 36, 37}[i++];
        for (int offset : new int[] {2, 102}) {
          assertEquals(185, decode(f, offset, 552));
          assertEquals(245, decode(f, offset + 32, 552));
          assertEquals(b, decode(f, offset + 64, 552));
          assertEquals(255 - b, decode(f, offset + 80, 552));
        }
      }
    }
  }

  @Test
  public void timers() {
    for (int[] vector :
        new int[][] {
          {1, 30, 95, 3, 1},
          {1, 60, 95, 3, 3},
          {0, 30, 161, 208, 255},
          {0, 60, 163, 208, 255},
          {0, 510, 161, 209, 255},
          {0, 1440, 191, 210, 255}
        }) {
      IrFrame f =
          vector[0] == 1
              ? IrEncoder.timerOn(vector[1])
              : IrEncoder.timerOff(vector[1], new AcState(true, 26));
      assertEquals(300, f.length);
      for (int p : new int[] {2, 102})
        for (int b : new int[] {178, 77, vector[2], 255 - vector[2], vector[3], vector[4]}) {
          assertEquals(b, decode(f, p, 552));
          p += 16;
        }
      assertEquals(213, decode(f, 202, 552));
      assertEquals(vector[0] == 1 ? 33 : 59, decode(f, 282, 552));
    }
    assertFalse(IrEncoder.supportsTimer(true, 90));
    assertFalse(IrEncoder.supportsTimer(false, 0));
    assertFalse(IrEncoder.supportsTimer(false, 630));
  }

  @Test
  public void timerKeepsModeAndFan() {
    for (int mode = 0; mode <= 4; mode++)
      for (int fan = 0; fan <= 3; fan++) {
        if ((mode == 1 || mode == 2) && fan != 0) continue;
        for (int t = 17; t <= 30; t++)
          for (int minutes = 30; minutes <= 1440; minutes += 30) {
            if (!IrEncoder.supportsTimer(false, minutes)) continue;
            AcState state = new AcState(true, t, mode, fan);
            int[] raw = IrEncoder.COOLIX.bytes(state);
            IrFrame f = IrEncoder.timerOff(minutes, state);
            for (int p : new int[] {2, 102}) {
              int b = decode(f, p + 32, 552), c = decode(f, p + 64, 552);
              assertEquals(raw[1] & 224, b & 224);
              assertEquals(raw[2] & 252, c & 252);
              assertEquals(minutes, 15 * (1 + (b & 31) + ((c & 3) << 5)));
            }
            assertEquals((213 + decode(f, 218, 552)) & 255, decode(f, 282, 552));
          }
      }
  }

  @Test
  public void dry26HalfHour() {
    IrFrame f = IrEncoder.timerOff(30, new AcState(true, 26, 1, 0));
    assertEquals(1, decode(f, 34, 552));
    assertEquals(0xd4, decode(f, 66, 552));
    assertEquals(0x65, decode(f, 218, 552));
    assertEquals(0x3a, decode(f, 282, 552));
  }
}

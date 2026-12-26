package io.github.yuan.xiaoxibyok;

import java.util.Arrays;

public final class ComposeBridgeTest {
  static void forwardInput(int lastMask) {
    // 13.2.1 ChatInputBar receives six change flags followed by three default masks.
    Object[] input = new Object[76];
    for (int i = 0; i < 67; i++) input[i] = new Object();
    input[18] = null;
    Arrays.fill(input, 67, 73, 0x6000006);
    input[73] = 0x40600;
    input[74] = 0x17100800;
    input[75] = lastMask;
    Object[] captured = input.clone();
    Object first = new Object(), second = new Object();
    Object[] a = ComposeBridge.childInput(input, first);
    Object[] b = ComposeBridge.childInput(input, second);
    if (a == b || !Arrays.equals(input, captured)) throw new AssertionError("shared input state");
    if (a[66] != first || b[66] != second) throw new AssertionError("child composer");
    for (int i = 0; i < captured.length; i++) {
      if (i == 66) continue;
      if (i >= 67 && i < 73) {
        if (!Integer.valueOf(0).equals(a[i]) || !Integer.valueOf(0).equals(b[i]))
          throw new AssertionError("stale change flag at " + i);
      } else if (a[i] != captured[i] || b[i] != captured[i]) {
        throw new AssertionError("lost argument or default mask at " + i);
      }
    }
  }

  public static void main(String[] args) {
    forwardInput(0);
    forwardInput(0xf);
    System.out.println("ComposeBridgeTest: child composers, flags and default masks passed");
  }
}

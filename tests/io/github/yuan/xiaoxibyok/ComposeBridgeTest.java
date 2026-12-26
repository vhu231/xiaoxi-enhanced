package io.github.yuan.xiaoxibyok;

import java.util.Arrays;

public final class ComposeBridgeTest {
  static void parentInput(int lastMask) {
    // 13.2.1 ChatInputBar receives six change flags followed by three default masks.
    Object[] input = new Object[76];
    for (int i = 0; i < 67; i++) input[i] = new Object();
    input[18] = null;
    Arrays.fill(input, 67, 73, 0x6000006);
    input[73] = 0x40600;
    input[74] = 0x17100800;
    input[75] = lastMask;
    Object[] captured = input.clone();
    if (!ComposeBridge.parentInput(input)) throw new AssertionError("parent call ignored");
    if (!Arrays.equals(input, captured)) throw new AssertionError("modified native arguments");
    input[67] = 0x6000007;
    if (ComposeBridge.parentInput(input)) throw new AssertionError("duplicate on local restart");
    input[67] = null;
    if (ComposeBridge.parentInput(input)) throw new AssertionError("missing change mask");
    for (int size : new int[] {0, 66, 75, 77}) {
      if (ComposeBridge.parentInput(Arrays.copyOf(captured, size)))
        throw new AssertionError("unexpected signature accepted: " + size);
    }
  }

  public static void main(String[] args) {
    parentInput(0);
    parentInput(0xf);
    System.out.println("ComposeBridgeTest: parent input, restarts and untouched arguments passed");
  }
}

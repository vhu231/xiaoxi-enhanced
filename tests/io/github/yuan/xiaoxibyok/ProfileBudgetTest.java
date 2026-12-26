package io.github.yuan.xiaoxibyok;

public final class ProfileBudgetTest {
  static void cap(int window, int output, int expected) {
    int actual = Profile.inputCap(window, output);
    if (actual != expected)
      throw new AssertionError(window + "/" + output + ": " + actual + " != " + expected);
  }

  static void invalid(int window, int output, int thinking) {
    try {
      Profile.validateBudget(window, output, thinking);
      throw new AssertionError("invalid budget accepted");
    } catch (IllegalArgumentException expected) {
      // The editor must reject this combination before persisting it.
    }
  }

  public static void main(String[] args) {
    cap(0, 0, 0);
    cap(4096, 0, 0);
    cap(5024, 0, 0);
    cap(5025, 0, 1);
    cap(8192, 6000, 1168);
    cap(8192, 8192, 0);
    cap(1000000, 16384, 963616);
    cap(1, Integer.MAX_VALUE, 0);
    Profile.validateBudget(0, 8192, 0);
    Profile.validateBudget(8192, 6000, 0);
    invalid(4096, 0, 0);
    invalid(8192, 8192, 0);
    invalid(-1, 0, 0);
    invalid(0, -1, 0);
    invalid(0, 0, -1);
    System.out.println("ProfileBudgetTest: host reserve, margin, fallback and validation passed");
  }
}

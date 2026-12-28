package dev.pdmv.os;

/** Pure selection policy: prefer the highest compatible refresh rate, then maximize pixels. */
final class DisplayPolicy {
    private DisplayPolicy() { }
    static int select(int[] widths, int[] heights, float[] rates, int current) {
        return NativeCore.displayPolicySelect(widths, heights, rates, current);
    }
}

package dev.pdmv.os;

/** Display cadence for a fresh motion; actual elapsed time for motion already in flight. */
final class FrameTiming {
    private FrameTiming(){}
    static float validRate(float hz){return Float.isFinite(hz)&&hz>=1f&&hz<=1000f?hz:60f;}
    static long budgetNanos(float hz){return Math.round(1_000_000_000.0/validRate(hz));}
    static float stepSeconds(float elapsed,boolean continuous,float hz){
        if(!continuous||!Float.isFinite(elapsed))return 1f/validRate(hz);
        return Math.max(0f,Math.min(elapsed,.25f));
    }
}

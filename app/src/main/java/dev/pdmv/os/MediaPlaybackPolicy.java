package dev.pdmv.os;

/** Bounded playback decisions, independent of transport and content protection. */
final class MediaPlaybackPolicy {
    static float gain(float value,boolean muted){
        return muted||!Float.isFinite(value)?0f:Math.max(0f,Math.min(1f,value));
    }
    static long seek(int encoded,int duration){
        if(duration<=0)return -1;
        long value=encoded>=0?encoded:Math.round(duration*Math.min(1d,(-1L-encoded)/1_000_000d));
        return Math.max(0,Math.min(duration,value));
    }
    static long retryDelay(int attempt){return attempt==0?500:attempt==1?1500:-1;}
    enum Failure { NETWORK,TIMEOUT,HTTP,LIVE_WINDOW,OTHER }
    static boolean retryable(Failure kind,int status){
        return kind==Failure.NETWORK||kind==Failure.TIMEOUT||kind==Failure.LIVE_WINDOW
            ||kind==Failure.HTTP&&(status==408||status==429||status>=500&&status<=599);
    }
    private MediaPlaybackPolicy(){}
}

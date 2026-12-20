package dev.pdmv.os;

public final class CheckMediaPlayback {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        for(float gain:new float[]{Float.NaN,Float.POSITIVE_INFINITY,Float.NEGATIVE_INFINITY,-2,0,.37f,1,8}){
            float actual=MediaPlaybackPolicy.gain(gain,false);
            check(Float.isFinite(actual)&&actual>=0&&actual<=1,"invalid volume escaped to audio sink");
            check(MediaPlaybackPolicy.gain(gain,true)==0,"muted mode leaked audio");
        }
        check(MediaPlaybackPolicy.gain(.37f,false)==.37f,"valid gain changed");
        check(MediaPlaybackPolicy.seek(-500001,10000)==5000,"fractional seek lost precision");
        check(MediaPlaybackPolicy.seek(-1,10000)==0,"zero fraction incorrect");
        check(MediaPlaybackPolicy.seek(-1000001,10000)==10000,"full fraction incorrect");
        for(int duration:new int[]{1,10000,Integer.MAX_VALUE})for(int position:new int[]{Integer.MIN_VALUE,-2000000,-500001,0,1,Integer.MAX_VALUE}){
            long target=MediaPlaybackPolicy.seek(position,duration);check(target>=0&&target<=duration,"seek overflowed duration");
        }
        check(MediaPlaybackPolicy.seek(100,0)==-1&&MediaPlaybackPolicy.seek(0,-1)==-1,"live duration invented");
        check(MediaPlaybackPolicy.retryDelay(0)>0&&MediaPlaybackPolicy.retryDelay(1)>0,"transient recovery disabled");
        check(MediaPlaybackPolicy.retryDelay(2)==-1&&MediaPlaybackPolicy.retryDelay(200)==-1,"unbounded retries");
        check(MediaPlaybackPolicy.retryable(MediaPlaybackPolicy.Failure.NETWORK,0)&&MediaPlaybackPolicy.retryable(MediaPlaybackPolicy.Failure.TIMEOUT,0)&&MediaPlaybackPolicy.retryable(MediaPlaybackPolicy.Failure.LIVE_WINDOW,0),"transient failures not recoverable");
        for(int status:new int[]{408,429,500,503,599})check(MediaPlaybackPolicy.retryable(MediaPlaybackPolicy.Failure.HTTP,status),"transient HTTP not recoverable");
        for(int status:new int[]{200,400,401,403,404,410})check(!MediaPlaybackPolicy.retryable(MediaPlaybackPolicy.Failure.HTTP,status),"permanent HTTP failure retried");
        check(!MediaPlaybackPolicy.retryable(MediaPlaybackPolicy.Failure.OTHER,0),"unsupported/protected media retried");
        System.out.println("PASS: finite bounded gain, exact fractional seeks, overflow safety and bounded transient-only recovery");
    }
}

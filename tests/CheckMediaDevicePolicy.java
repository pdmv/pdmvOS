package dev.pdmv.os;
import java.util.Arrays;
public final class CheckMediaDevicePolicy {
    static void check(boolean okay){if(!okay)throw new AssertionError("media capability policy");}
    static void choose(int[] expected,int w,int h,double refresh,boolean software,MediaDevicePolicy.Support support){check(Arrays.equals(expected,MediaDevicePolicy.choose(w,h,refresh,software,support)));}
    public static void main(String[] args){
        check(MediaDevicePolicy.directVideo(3840,2160,1920,1080));
        check(!MediaDevicePolicy.directVideo(1920,1080,1920,1080));
        check(!MediaDevicePolicy.directVideo(3840,2160,0,0));
        choose(new int[]{3840,2160,60},3840,2160,59.94,false,(w,h,f)->f<=59.94);
        choose(new int[]{3840,2160,30},3840,2160,60,false,(w,h,f)->f<=30);
        choose(new int[]{1920,1080,50},1920,1080,50,false,(w,h,f)->true);
        choose(new int[]{1280,720,30},3840,2160,60,true,(w,h,f)->true);
        choose(new int[]{1366,768,60},1366,768,60,false,(w,h,f)->true);
        choose(new int[]{640,360,30},1280,720,30,true,(w,h,f)->w<=640&&h<=360);
        choose(null,3840,2160,60,false,(w,h,f)->false);
        choose(null,3840,2160,Double.NaN,false,(w,h,f)->true);
        System.out.println("PASS: capability-selected cadence, native panel geometry, software fallback, unusual displays and missing capabilities");
    }
}

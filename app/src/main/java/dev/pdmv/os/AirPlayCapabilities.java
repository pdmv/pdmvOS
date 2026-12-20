package dev.pdmv.os;

import android.content.Context;
import android.graphics.Point;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.view.Display;
import android.view.WindowManager;
import androidx.media3.common.util.Util;

/** Receiver display limits derived from panel and hardware AVC decoder capability. */
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
final class AirPlayCapabilities {
    final int width,height,fps;final boolean lowLatency;final String decoderName;
    private AirPlayCapabilities(int width,int height,int fps,boolean lowLatency,String decoderName){
        this.width=width;this.height=height;this.fps=fps;this.lowLatency=lowLatency;this.decoderName=decoderName;
    }
    static Point panelSize(Context context){
        try{return Util.getCurrentDisplayModeSize(context);}catch(RuntimeException failure){
            android.util.DisplayMetrics pixels=context.getResources().getDisplayMetrics();
            return new Point(pixels.widthPixels,pixels.heightPixels);
        }
    }
    static boolean software(MediaCodecInfo codec){
        if(android.os.Build.VERSION.SDK_INT>=29)return codec.isSoftwareOnly()||!codec.isHardwareAccelerated();
        String name=codec.getName().toLowerCase(java.util.Locale.ROOT);
        return name.startsWith("omx.google.")||name.startsWith("c2.android.")
            ||name.startsWith("omx.ffmpeg.")||name.contains(".sw.")||name.contains(".software.");
    }
    static AirPlayCapabilities inspect(Context context){
        Point panel=panelSize(context);
        try{
            Display display=context.getSystemService(WindowManager.class).getDefaultDisplay();
            double refresh=display.getRefreshRate();
            MediaCodecInfo[] codecs=new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();
            for(boolean software:new boolean[]{false,true}){
                int[] best=null;boolean lowLatency=false;String name=null;
                for(MediaCodecInfo codec:codecs){
                    if(codec.isEncoder()||software(codec)!=software)continue;
                    for(String mime:codec.getSupportedTypes())if(mime.equalsIgnoreCase("video/avc"))try{
                        MediaCodecInfo.CodecCapabilities caps=codec.getCapabilitiesForType(mime);
                        MediaCodecInfo.VideoCapabilities video=caps.getVideoCapabilities();if(video==null)continue;
                        int[] choice=MediaDevicePolicy.choose(panel.x,panel.y,refresh,software,(w,h,f)->{try{return video.areSizeAndRateSupported(w,h,f);}catch(IllegalArgumentException invalid){return false;}});
                        if(choice!=null&&(best==null||(long)choice[0]*choice[1]>(long)best[0]*best[1]
                            ||choice[0]==best[0]&&choice[1]==best[1]&&choice[2]>best[2])){
                            best=choice;name=codec.getName();lowLatency=caps.isFeatureSupported("low-latency");
                        }
                    }catch(RuntimeException brokenCodec){}
                }
                if(best!=null)return new AirPlayCapabilities(best[0],best[1],best[2],lowLatency,name);
            }
        }catch(RuntimeException unavailable){}
        // Query failure is not evidence that a device can decode 1080p60.
        return new AirPlayCapabilities(Math.max(320,Math.min(1280,panel.x)&~1),
            Math.max(240,Math.min(720,panel.y)&~1),30,false,null);
    }
}

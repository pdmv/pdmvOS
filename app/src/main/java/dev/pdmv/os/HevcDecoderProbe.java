package dev.pdmv.os;

import android.content.Context;
import android.graphics.SurfaceTexture;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.SystemClock;
import android.view.Surface;
import java.nio.ByteBuffer;

/** Decode our unencrypted black-frame fixture off the UI thread before advertising HEVC. */
final class HevcDecoderProbe {
    static String find(Context context,AirPlayCapabilities profile){
        try{
            byte[] csd,frame;
            try(java.io.InputStream in=context.getAssets().open("codec-probes/hevc-main.csd")){csd=read(in);}
            try(java.io.InputStream in=context.getAssets().open("codec-probes/hevc-main.frame")){frame=read(in);}
            for(MediaCodecInfo info:new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()){
                if(info.isEncoder()||AirPlayCapabilities.software(info))continue;
                for(String mime:info.getSupportedTypes())if("video/hevc".equalsIgnoreCase(mime)){
                    try{
                        MediaCodecInfo.VideoCapabilities caps=info.getCapabilitiesForType(mime).getVideoCapabilities();
                        if(caps==null||!caps.areSizeAndRateSupported(profile.width,profile.height,Math.min(profile.fps,59.94)))continue;
                        if(decode(info.getName(),csd,frame))return info.getName();
                    }catch(RuntimeException brokenCodec){}
                }
            }
        }catch(Exception unavailable){android.util.Log.w("AirPlayReceiver","HEVC probe unavailable: "+unavailable.getClass().getSimpleName());}
        return null;
    }
    private static byte[] read(java.io.InputStream in)throws java.io.IOException {
        java.io.ByteArrayOutputStream out=new java.io.ByteArrayOutputStream();byte[] b=new byte[4096];int n;
        while((n=in.read(b))!=-1)out.write(b,0,n);return out.toByteArray();
    }
    private static boolean decode(String name,byte[] csd,byte[] frame){
        MediaCodec codec=null;SurfaceTexture texture=null;Surface surface=null;
        try{
            texture=new SurfaceTexture(false);texture.setDefaultBufferSize(320,240);surface=new Surface(texture);
            codec=MediaCodec.createByCodecName(name);
            MediaFormat format=MediaFormat.createVideoFormat("video/hevc",320,240);
            format.setByteBuffer("csd-0",ByteBuffer.wrap(csd));
            codec.configure(format,surface,null,0);codec.start();
            long deadline=SystemClock.elapsedRealtime()+1000;boolean submitted=false,eos=false;
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            while(SystemClock.elapsedRealtime()<deadline){
                if(!submitted){int index=codec.dequeueInputBuffer(10000);if(index>=0){
                    ByteBuffer input=codec.getInputBuffer(index);if(input==null||input.remaining()<frame.length)return false;
                    input.put(frame);codec.queueInputBuffer(index,0,frame.length,123456,0);submitted=true;
                }}
                if(submitted&&!eos){int end=codec.dequeueInputBuffer(0);if(end>=0){codec.queueInputBuffer(end,0,0,123457,MediaCodec.BUFFER_FLAG_END_OF_STREAM);eos=true;}}
                int index=codec.dequeueOutputBuffer(info,10000);
                if(index>=0){boolean picture=info.presentationTimeUs==123456;codec.releaseOutputBuffer(index,false);if(picture)return true;}
            }
        }catch(Exception failed){android.util.Log.i("AirPlayReceiver","HEVC decode probe failed: "+name);}
        finally{
            if(codec!=null){try{codec.stop();}catch(RuntimeException ignored){}try{codec.release();}catch(RuntimeException ignored){}}
            if(surface!=null)surface.release();if(texture!=null)texture.release();
        }
        return false;
    }
}

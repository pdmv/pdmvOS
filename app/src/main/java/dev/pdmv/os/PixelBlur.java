package dev.pdmv.os;

/** Three box passes retaining fractional channel precision until the final 8-bit output. */
final class PixelBlur {
    private PixelBlur(){}
    static void apply(int[] pixels,int width,int height,int radius){
        NativeCore.pixelBlurApply(pixels,width,height,radius);
    }
    static void blend(int[] low,int[] high,int[] out,int length,int alpha){
        NativeCore.pixelBlurBlend(low,high,out,length,alpha);
    }
}

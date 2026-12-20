package dev.pdmv.os;

import android.graphics.*;

/** Pixel-only preparation on the serial maintenance worker; never touches vendor Drawables. */
final class ArtworkMasker {
    private int[] sourcePixels,maskedPixels;
    private final float[] vertices=new float[266];
    Bitmap mask(Bitmap source){
        return mask(source,true);
    }
    Bitmap mask(Bitmap source,boolean prepareTexture){
        if(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())throw new IllegalStateException("Artwork pixels require worker");
        int w=source.getWidth(),h=source.getHeight(),gutter=Math.max(2,w/252),mw=w+2*gutter,mh=h+2*gutter;
        Bitmap masked=Bitmap.createBitmap(mw,mh,Bitmap.Config.ARGB_8888);
        Canvas c=new Canvas(masked);c.translate(gutter,gutter);
        Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        paint.setShader(new BitmapShader(source,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP));
        float radius=ArtworkTransform.sourceRadius(UiGeometry.TILE_RADIUS,w,UiGeometry.TILE_MAX_WIDTH);
        // Match the UI path cache's radius quantization exactly.
        UiGeometry.squircleVertices(0,0,w,h,Math.round(radius),3.05f,vertices);
        Path path=new Path();path.moveTo(vertices[0],vertices[1]);
        for(int i=2;i<vertices.length;i+=2)path.lineTo(vertices[i],vertices[i+1]);
        path.close();c.drawPath(path,paint);
        if(sourcePixels==null||sourcePixels.length!=w*h)sourcePixels=new int[w*h];
        if(maskedPixels==null||maskedPixels.length!=mw*mh)maskedPixels=new int[mw*mh];
        source.getPixels(sourcePixels,0,w,0,0,w,h);
        masked.getPixels(maskedPixels,0,mw,0,0,mw,mh);
        ArtworkTransform.smoothCorners(sourcePixels,maskedPixels,w,h,gutter,radius,3.05f);
        masked.setPixels(maskedPixels,0,mw,0,0,mw,mh);
        if(prepareTexture){masked.setHasMipMap(true);masked.prepareToDraw();}return masked;
    }
    void clear(){sourcePixels=null;maskedPixels=null;}
}

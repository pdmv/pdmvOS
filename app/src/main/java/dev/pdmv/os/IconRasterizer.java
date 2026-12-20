package dev.pdmv.os;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;

/** White coverage masks, area filtered once off the rendering thread. */
final class IconRasterizer {
    static Bitmap mask(Drawable icon,int edge){
        // These masks render at half size. Integrate a whole destination-pixel
        // footprint BEFORE bilinear sampling; bilinear alone skips source pixels
        // at fractional translations even with a 2x texture.
        return rasterize(icon,edge,2);
    }
    static Bitmap rasterize(Drawable icon,int edge){
        return rasterize(icon,edge,1);
    }
    private static Bitmap rasterize(Drawable icon,int edge,int footprint){
        final int factor=4,large=edge*factor;
        Bitmap high=Bitmap.createBitmap(large,large,Bitmap.Config.ARGB_8888);
        icon.setBounds(0,0,large,large);icon.setTint(Color.WHITE);icon.setAlpha(255);
        icon.draw(new Canvas(high));
        int[] pixels=new int[large*large],out=new int[edge*edge];
        high.getPixels(pixels,0,large,0,0,large,large);high.recycle();
        // Summed-area coverage avoids re-reading 64 samples per texel. Reuse
        // the source array; sums stay within int for these bounded icon sizes.
        for(int y=0;y<large;y++){
            int row=0;
            for(int x=0;x<large;x++){
                int i=y*large+x;row+=pixels[i]>>>24;
                pixels[i]=row+(y==0?0:pixels[i-large]);
            }
        }
        int kernel=factor*footprint,offset=(kernel-factor)/2,count=kernel*kernel;
        for(int y=0;y<edge;y++)for(int x=0;x<edge;x++){
            int left=Math.max(0,x*factor-offset),top=Math.max(0,y*factor-offset);
            int right=Math.min(large,x*factor-offset+kernel)-1,bottom=Math.min(large,y*factor-offset+kernel)-1;
            int sum=pixels[bottom*large+right];
            if(left>0)sum-=pixels[bottom*large+left-1];
            if(top>0)sum-=pixels[(top-1)*large+right];
            if(left>0&&top>0)sum+=pixels[(top-1)*large+left-1];
            out[y*edge+x]=((sum+count/2)/count<<24)|0x00ffffff;
        }
        Bitmap image=Bitmap.createBitmap(out,edge,edge,Bitmap.Config.ARGB_8888);
        image.setHasMipMap(true);image.prepareToDraw();return image;
    }
    private IconRasterizer(){}
}

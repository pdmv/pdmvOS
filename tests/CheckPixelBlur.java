package dev.pdmv.os;
import java.util.*;
public final class CheckPixelBlur {
    static int[] reference(int[] source,int w,int h,int r){
        double[][] a=new double[source.length][3],b=new double[source.length][3];int d=2*r+1;
        for(int i=0;i<source.length;i++)for(int c=0;c<3;c++)a[i][c]=(source[i]>>>(16-c*8))&255;
        for(int pass=0;pass<3;pass++){
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)for(int c=0;c<3;c++){
                double sum=0;for(int i=-r;i<=r;i++)sum+=a[y*w+Math.max(0,Math.min(w-1,x+i))][c];b[y*w+x][c]=sum/d;
            }
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)for(int c=0;c<3;c++){
                double sum=0;for(int i=-r;i<=r;i++)sum+=b[Math.max(0,Math.min(h-1,y+i))*w+x][c];a[y*w+x][c]=sum/d;
            }
        }
        int[] out=new int[source.length];for(int i=0;i<out.length;i++)out[i]=0xff000000|((int)Math.round(a[i][0])<<16)|((int)Math.round(a[i][1])<<8)|(int)Math.round(a[i][2]);return out;
    }
    public static void main(String[] args){
        Random random=new Random(64);int cases=0,max=0;
        for(int w:new int[]{1,2,7,32,65})for(int h:new int[]{1,3,19})for(int r:new int[]{0,1,3,6,12}){
            int[] a=new int[w*h];for(int i=0;i<a.length;i++)a[i]=random.nextInt();int[] expected=reference(a,w,h,r);
            PixelBlur.apply(a,w,h,r);
            for(int i=0;i<a.length;i++){
                if((a[i]>>>24)!=255)throw new AssertionError("blur opacity changed");
                for(int shift:new int[]{0,8,16}){
                    int error=Math.abs(((a[i]>>>shift)&255)-((expected[i]>>>shift)&255));max=Math.max(max,error);
                    if(error>1)throw new AssertionError("blur precision error "+w+"x"+h+" r="+r+" delta="+error);
                }
            }
            cases++;
        }
        System.out.println("PASS: high precision blur across "+cases+" cases, maximum channel error="+max);
    }
}

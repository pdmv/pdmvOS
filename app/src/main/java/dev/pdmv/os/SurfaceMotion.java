package dev.pdmv.os;

/** Shared raw-oscillator pose. Only opacity is clipped at equilibrium. */
public final class SurfaceMotion {
    public static final int MENU=0,DIALOG=1;
    private SurfaceMotion(){}
    public static final class Frame {
        public float y,scaleX,scaleY,alpha;
        private final float[] values=new float[4];
        private float previousP=Float.NaN,previousV=Float.NaN;
        private int previousKind=-1;
    }
    public static void resolve(int kind,float progress,float velocity,Frame out){
        if(out.previousKind==kind&&out.previousP==progress&&out.previousV==velocity)return;
        NativeCore.surfaceMotionPose(kind,progress,velocity,out.values);
        out.y=out.values[0];out.scaleX=out.values[1];out.scaleY=out.values[2];out.alpha=out.values[3];
        out.previousKind=kind;out.previousP=progress;out.previousV=velocity;
    }
}

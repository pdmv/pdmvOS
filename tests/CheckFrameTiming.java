package dev.pdmv.os;

public final class CheckFrameTiming {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        for(float hz:new float[]{24,30,50,59.94f,60,90,119.88f,120,144,165,240,360}){
            float period=1f/hz;check(Math.abs(FrameTiming.stepSeconds(60f,false,hz)-period)<1e-7,"idle start must follow panel cadence");
            check(Math.abs(FrameTiming.budgetNanos(hz)/1e9-period)<1e-7,"budget does not match panel");
            for(float missed:new float[]{1,2,3,7,12}){
                float elapsed=period*missed;check(Math.abs(FrameTiming.stepSeconds(elapsed,true,hz)-Math.min(elapsed,.25f))<1e-7,"lost elapsed time");
            }
            SpringValue a=new SpringValue(0,400,28),b=new SpringValue(0,400,28);a.aim(1);b.aim(1);
            float t=0;boolean moving=false;java.util.Random jitter=new java.util.Random(27);
            while(t<.7f){float dt=t==0?FrameTiming.stepSeconds(30,false,hz):Math.min(.7f-t,period*(.5f+jitter.nextFloat()));a.update(dt);t+=dt;moving=true;}
            for(int i=0;i<70;i++)b.update(.01f);
            check(moving&&Math.abs(a.value-b.value)<.0006f&&Math.abs(a.velocity-b.velocity)<.02f,"jitter changed spring trajectory at "+hz);
        }
        for(float bad:new float[]{0,-1,Float.NaN,Float.POSITIVE_INFINITY})check(FrameTiming.validRate(bad)==60,"invalid rate fallback");
        check(FrameTiming.stepSeconds(-1,true,120)==0,"backward clock advanced motion");
        check(FrameTiming.stepSeconds(30,true,120)==.25f,"pause gap not bounded");
        System.out.println("PASS: 24-360 Hz first frame, jitter, dropped frames, pause gap and invalid display rates");
    }
}

package dev.pdmv.os;

/** Adversarial retargets, changing forces and irregular cadence; not an FPS simulation. */
public final class CheckMotionStress {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    public static void main(String[] args){
        float[][] profiles={{400,28},{440,31},{460,32},{560,38},{540,34},{300,25},{400,34},{420,26},{900,52},{360,38},{440,42},{400,40}};
        int steps=0;
        for(int hz:new int[]{24,30,50,60,90,120,144,165,240,360})for(int seed:new int[]{27,2712,9107})for(float[] profile:profiles){
            java.util.Random random=new java.util.Random(seed);SpringValue spring=new SpringValue(0,profile[0],profile[1]);
            for(int frame=0;frame<800;frame++){
                if(frame%3==0){float x=spring.value,v=spring.velocity;spring.aim(random.nextInt(6),profile[0],profile[1]);check(x==spring.value&&v==spring.velocity,"retarget jumped state");}
                float dt=frame%97==0?.14f:frame%53==0?.25f:(.7f+random.nextFloat()*.6f)/hz;spring.update(dt);steps++;
                check(Float.isFinite(spring.value)&&Float.isFinite(spring.velocity),"nonfinite state");
                check(Math.abs(spring.value)<12&&Math.abs(spring.velocity)<250,"unbounded spring under repeated reversal");
            }
            spring.aim(0);for(int frame=0;frame<hz*3;frame++)spring.update(1f/hz);
            check(!spring.busy()&&spring.value==0&&spring.velocity==0,"motion does not stop at rest");
        }
        System.out.println("PASS: "+steps+" adversarial spring steps, 10 cadences, 3 seeds, 12 UI profiles, stall/reversal/exact rest");
    }
}

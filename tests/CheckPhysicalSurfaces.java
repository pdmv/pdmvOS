package dev.pdmv.os;

/** Physical pose contracts: raw overshoot, momentum and exact resting geometry. */
public final class CheckPhysicalSurfaces {
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        for(int kind:new int[]{SurfaceMotion.MENU,SurfaceMotion.DIALOG}){
            SurfaceMotion.Frame f=new SurfaceMotion.Frame();SurfaceMotion.resolve(kind,1f,0f,f);
            check(f.y==0&&f.scaleX==1&&f.scaleY==1&&f.alpha==1,"resting design changed");
            SurfaceMotion.resolve(kind,1.025f,0f,f);
            check(f.y<0&&f.scaleX>1&&f.alpha==1,"spatial overshoot clipped at equilibrium");
            for(int hz:new int[]{24,30,50,60,90,120,144,165,240,360}){
                SpringValue spring=new SpringValue(0,MotionProfile.DIALOG_OPEN_K,MotionProfile.DIALOG_OPEN_D);spring.aim(1);
                float peak=0;
                for(int i=0;i<hz;i++){spring.update(1f/hz);peak=Math.max(peak,spring.value);SurfaceMotion.resolve(kind,spring.value,spring.velocity,f);check(f.scaleX>.8f&&f.scaleY>.8f&&f.alpha>=0&&f.alpha<=1,"invalid surface pose");}
                check(peak>1.01f&&peak<1.08f,"physical settle absent or excessive");
                check(!spring.busy(),"physical surface keeps rendering at rest");
                spring.value=.55f;spring.velocity=4f;SurfaceMotion.resolve(kind,spring.value,spring.velocity,f);float y=f.y,sx=f.scaleX,sy=f.scaleY;
                spring.aim(0,MotionProfile.DIALOG_CLOSE_K,MotionProfile.DIALOG_CLOSE_D);SurfaceMotion.resolve(kind,spring.value,spring.velocity,f);
                check(f.y==y&&f.scaleX==sx&&f.scaleY==sy,"reversal discarded momentum or teleported");
            }
        }
        check(UiGeometry.popupItemScale(1,-.08f)>1,"released button rebound clipped");
        SpringValue selection=new SpringValue(0,MotionProfile.MENU_SELECTION_K,MotionProfile.MENU_SELECTION_D);selection.aim(1);selection.update(.03f);
        check(selection.velocity>0,"selection has no inertia");float velocity=selection.velocity;selection.aim(0);check(selection.velocity==velocity,"selection reversal reset velocity");
        System.out.println("PASS: physical surface overshoot, exact rest, 24-360 Hz, reversal continuity and signed button rebound");
    }
}

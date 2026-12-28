package dev.pdmv.os;

/**
 * pdmvOS motion language.
 *
 * Values intentionally differ by interaction context. Frequent focus movement starts
 * immediately but has a visible soft settle; press feedback is quicker; large spatial
 * transitions are longer so users can track where content moved. Every spring is
 * interruptible and retains its velocity when the target changes.
 */
public final class MotionProfile {
    private MotionProfile(){}
    public static float arrangeAngle(double seconds,int identity,boolean selected){
        return NativeCore.motionArrangeAngle(seconds,identity,selected);
    }
    /** Inertial lean opposes actual travel speed, not the requested DPAD direction. */
    public static float reorderTilt(float vx,float vy,boolean selected){
        if(vx==0f&&vy==0f)return 0f;
        return NativeCore.motionReorderTilt(vx,vy,selected);
    }
    /** Smooth bounded strain from kinetic energy; zero speed means no deformation. */
    public static float strain(float velocity,float referenceSpeed,float maximum){
        if(velocity==0f)return 0f;
        return NativeCore.motionStrain(velocity,referenceSpeed,maximum);
    }
    public static float stepExponential(float value,float target,float dt,float tau,float epsilon){
        if(value==target)return target;
        return NativeCore.motionStepExponential(value,target,dt,tau,epsilon);
    }
    public static void clockCharTransition(float progress,int slot,int totalSlots,float travelY,float[] out7){
        NativeCore.motionClockCharTransition(progress,slot,totalSlots,travelY,out7);
    }
    public static void resolveTileTransform(
            float x,float y,float scaleVal,float pushed,float presenceVal,
            boolean retired,boolean exiting,boolean selected,boolean traveling,
            boolean dock,boolean edgeStretched,
            float canvasLeft,float canvasTop,float canvasScale,
            float edgeX,float edgeY,float edgeAnchorX,float edgeAnchorY,
            float vx,float vy,float scrollStrain,
            float offsetX,float offsetY,float drawerVal,boolean hiddenForMorph,
            float[] out8){
        NativeCore.motionResolveTileTransform(
                x,y,scaleVal,pushed,presenceVal,retired,exiting,selected,traveling,
                dock,edgeStretched,canvasLeft,canvasTop,canvasScale,
                edgeX,edgeY,edgeAnchorX,edgeAnchorY,vx,vy,scrollStrain,
                offsetX,offsetY,drawerVal,hiddenForMorph,out8);
    }

    /** Per-node memoization: settled tiles keep their exact native pose during other animations. */
    static final class TileTransform {
        final float[] values=new float[8];
        private final float[] inputs=new float[18],previous=new float[18];
        private int flags=-1;
        void resolve(float x,float y,float scaleVal,float pushed,float presenceVal,
                boolean retired,boolean exiting,boolean selected,boolean traveling,boolean dock,boolean edgeStretched,
                float canvasLeft,float canvasTop,float canvasScale,float edgeX,float edgeY,float anchorX,float anchorY,
                float vx,float vy,float scrollStrain,float offsetX,float offsetY,float drawerVal,boolean hidden){
            inputs[0]=x;inputs[1]=y;inputs[2]=scaleVal;inputs[3]=pushed;inputs[4]=presenceVal;
            inputs[5]=canvasLeft;inputs[6]=canvasTop;inputs[7]=canvasScale;
            inputs[8]=edgeX;inputs[9]=edgeY;inputs[10]=anchorX;inputs[11]=anchorY;
            inputs[12]=vx;inputs[13]=vy;inputs[14]=scrollStrain;inputs[15]=offsetX;inputs[16]=offsetY;inputs[17]=drawerVal;
            int next=(retired?1:0)|(exiting?2:0)|(selected?4:0)|(traveling?8:0)|(dock?16:0)|(edgeStretched?32:0)|(hidden?64:0);
            if(flags==next&&java.util.Arrays.equals(inputs,previous))return;
            resolveTileTransform(x,y,scaleVal,pushed,presenceVal,retired,exiting,selected,traveling,dock,edgeStretched,
                canvasLeft,canvasTop,canvasScale,edgeX,edgeY,anchorX,anchorY,vx,vy,scrollStrain,offsetX,offsetY,drawerVal,hidden,values);
            System.arraycopy(inputs,0,previous,0,inputs.length);flags=next;
        }
    }

    // Focus: prompt response with a restrained elastic settle.
    public static final float FOCUS_IN_K=400f, FOCUS_IN_D=28f;
    public static final float FOCUS_OUT_K=440f, FOCUS_OUT_D=31f;

    // Labels are quieter and slightly more damped than tiles.
    public static final float LABEL_IN_K=440f, LABEL_IN_D=40f;
    public static final float LABEL_OUT_K=520f, LABEL_OUT_D=44f;

    // Reorder neighbors should glide into vacancies, not snap.
    public static final float REORDER_K=320f, REORDER_D=29f;

    // Large surfaces carry more mass than selection and press feedback.
    public static final float DRAWER_OPEN_K=360f, DRAWER_OPEN_D=38f;
    public static final float DRAWER_CLOSE_K=440f,DRAWER_CLOSE_D=42f;
    public static final float SCROLL_K=400f, SCROLL_D=40f;
    public static final float SETTINGS_OPEN_K=340f, SETTINGS_OPEN_D=36f;
    public static final float SETTINGS_CLOSE_K=420f,SETTINGS_CLOSE_D=40f;

    // Press engages immediately but releases with a softer rebound.
    public static final float PRESS_IN_K=900f, PRESS_IN_D=52f;
    public static final float PRESS_OUT_K=420f,PRESS_OUT_D=26f;

    public static final float HEADER_IN_K=400f, HEADER_IN_D=28f;
    public static final float HEADER_OUT_K=440f,HEADER_OUT_D=31f;

    // Menus are light surfaces; travel is short and response is immediate.
    public static final float MENU_OPEN_K=460f, MENU_OPEN_D=32f;
    public static final float MENU_CLOSE_K=560f,MENU_CLOSE_D=38f;
    public static final float MENU_SELECTION_K=540f,MENU_SELECTION_D=34f;
    public static final float LAUNCH_K=480f,LAUNCH_D=40f;
    // Unit-mass underdamped return: momentum crosses equilibrium, then dissipates.
    public static final float RETURN_K=240f,RETURN_D=25f;

    public static final float DIALOG_OPEN_K=300f,DIALOG_OPEN_D=25f;
    public static final float DIALOG_CLOSE_K=400f,DIALOG_CLOSE_D=34f;
    public static final float TOAST_OPEN_K=300f,TOAST_OPEN_D=25f;
    public static final float TOAST_CLOSE_K=360f,TOAST_CLOSE_D=32f;
    public static final float SELECTION_K=620f, SELECTION_D=38f;

    // Initial velocity makes the first frame perceptible; no waiting for focus-out.
    public static final float FOCUS_ENTER_VELOCITY=1.4f;
    public static final float FOCUS_LEAVE_VELOCITY=1.7f;
    public static final float LABEL_ENTER_VELOCITY=.6f;
    public static final float LABEL_LEAVE_VELOCITY=.8f;
    public static final float FOCUS_LIFT=3.4f;
    public static final float FOCUS_GROWTH=0.115f;
    public static final float PRESS_DEPTH=0.030f;
    public static final float MENU_START_SCALE=.966f;
    public static final float MENU_START_Y=10f;
    public static final float LABEL_START_Y=-14f; // labels descend into place
}

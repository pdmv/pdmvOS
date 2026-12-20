package dev.pdmv.os;

/** Device-independent decisions; codec support is always supplied by the platform. */
final class MediaDevicePolicy {
    interface Support { boolean supports(int width,int height,double fps); }
    static boolean directVideo(int panelWidth,int panelHeight,int windowWidth,int windowHeight){
        return windowWidth>0&&windowHeight>0&&panelWidth>0&&panelHeight>0
            &&(panelWidth>windowWidth||panelHeight>windowHeight);
    }
    static int[] choose(int panelWidth,int panelHeight,double refresh,boolean software,Support support){
        if(panelWidth<=0||panelHeight<=0||!Double.isFinite(refresh)||refresh<=0)return null;
        int maxWidth=Math.min(software?1280:3840,panelWidth)&~1;
        int maxHeight=Math.min(software?720:2160,panelHeight)&~1;
        double maxFps=Math.min(software?30:60,refresh);
        int[] best=null;
        for(int[] size:new int[][]{{maxWidth,maxHeight},{3840,2160},{2560,1440},{1920,1080},{1280,720},{960,540},{854,480},{640,360}}){
            if(size[0]<320||size[1]<240||size[0]>maxWidth||size[1]>maxHeight)continue;
            for(int fps:new int[]{60,50,48,30,25,24,20,15}){
                // 59.94/29.97 displays belong to the corresponding nominal cadence.
                if(fps>maxFps+.1)continue;
                if(support.supports(size[0],size[1],Math.min(fps,maxFps))){
                    if(best==null||(long)size[0]*size[1]>(long)best[0]*best[1]
                        ||size[0]==best[0]&&size[1]==best[1]&&fps>best[2])best=new int[]{size[0],size[1],fps};
                    break;
                }
            }
        }
        return best;
    }
}

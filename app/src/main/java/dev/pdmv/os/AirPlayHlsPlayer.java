package dev.pdmv.os;

import android.content.Context;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.SeekParameters;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Surface;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Android HTTP playback. Media3 player and all of its callbacks belong to one worker. */
@androidx.annotation.OptIn(markerClass=androidx.media3.common.util.UnstableApi.class)
final class AirPlayHlsPlayer {
    interface Bridge {
        byte[] url(int session);
        void report(int session,int position,int duration,int ready,boolean playing);
    }
    private static final class NativeBridge implements Bridge {
        public byte[] url(int id){return NativeCore.airplayHlsUrl(id);}
        public void report(int id,int position,int duration,int ready,boolean playing){
            NativeCore.airplayHlsReport(id,position,duration,ready,playing?1:0);
        }
    }
    private static final long START_TIMEOUT_MS=20_000;
    private final Bridge bridge;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final AtomicBoolean queued=new AtomicBoolean();
    private volatile Request desired;
    private volatile Snapshot snapshot=new Snapshot(0,AirPlayReceiver.IDLE,0,0);
    private Handler worker;
    // UI-owned route and Surface; requests crossing to the worker are immutable.
    private int requestedSession,generation,acknowledgedGeneration=-1;
    private Surface requestedSurface;
    // Worker-owned decoder state. Never read the player from the UI thread.
    private ExoPlayer player;
    private volatile Context context;
    private Request applied;
    private Surface attachedSurface;
    private int width,height,state,attempts,lastPosition,lastDuration,resumePosition;
    private long bufferingSince;
    private boolean prepared,playingRequested,buffering,retrying,initialSeekApplied;
    private final Runnable timeout=()->fail("startup timeout");
    private final Runnable retry=()->{
        retrying=false;
        if(current())startIfReady();
    };
    private final Runnable progress=new Runnable(){public void run(){
        if(!current()||!prepared||player==null)return;
        try{
            lastPosition=position(player.getCurrentPosition());lastDuration=position(player.getDuration());
            if(buffering&&applied.play&&SystemClock.uptimeMillis()-bufferingSince>15_000){recover(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,0);return;}
            report(lastPosition,lastDuration,buffering?2:1,player.isPlaying());
            worker.postDelayed(this,250);
        }catch(RuntimeException failure){fail("progress unavailable");}
    }};
    AirPlayHlsPlayer(){this(new NativeBridge());}
    AirPlayHlsPlayer(Bridge bridge){this.bridge=bridge;}
    void configure(Context context){this.context=context.getApplicationContext();}
    private static int position(long value){return (int)Math.max(0,Math.min(Integer.MAX_VALUE,value));}
    private static final class Request {
        final int id,generation,revision,position;final boolean play;final float gain;final String url;final Surface surface;
        Request(int id,int generation,int revision,int position,boolean play,float gain,String url,Surface surface){
            this.id=id;this.generation=generation;this.revision=revision;this.position=position;
            this.play=play;this.gain=gain;this.url=url;this.surface=surface;
        }
    }
    private static final class Snapshot {
        final int generation,state,width,height;
        Snapshot(int generation,int state,int width,int height){this.generation=generation;this.state=state;this.width=width;this.height=height;}
    }
    boolean update(int[] status,boolean muted){
        int id=status[4];
        if(id==0){if(requestedSession!=0)clear();return false;}
        Request old=desired;String url=old==null?null:old.url;
        if(id!=requestedSession){
            byte[] location=bridge.url(id);if(location==null){clear();return false;}
            url=new String(location,StandardCharsets.UTF_8);requestedSession=id;generation++;
        }
        float gain=MediaPlaybackPolicy.gain(Float.intBitsToFloat(status[8]),muted);
        if(old==null||old.generation!=generation||old.revision!=status[5]||old.position!=status[6]
            ||old.play!=(status[7]!=0)||old.gain!=gain||old.surface!=requestedSurface){
            submit(new Request(id,generation,status[5],status[6],status[7]!=0,gain,url,requestedSurface));
        }
        Snapshot value=snapshot;
        int state=value.generation==generation?value.state:AirPlayReceiver.CONNECTING;
        status[0]=state;status[1]=value.generation==generation?value.width:0;
        status[2]=value.generation==generation?value.height:0;status[3]=-id;
        if((state==AirPlayReceiver.FAILED||state==AirPlayReceiver.IDLE)&&acknowledgedGeneration!=generation){
            acknowledgedGeneration=generation;int token=generation;
            worker.post(()->{if(applied!=null&&applied.generation==token)report(0,0,-1,false);});
        }
        return true;
    }
    boolean active(){return requestedSession!=0;}
    void setSurface(Surface surface){
        requestedSurface=surface;Request old=desired;
        if(old!=null&&old.id!=0&&old.surface!=surface)
            submit(new Request(old.id,old.generation,old.revision,old.position,old.play,old.gain,old.url,surface));
    }
    void clear(){
        requestedSession=0;generation++;
        if(worker!=null)submit(new Request(0,generation,0,0,false,0,null,null));
    }
    private void submit(Request request){
        desired=request;
        if(worker==null){
            HandlerThread thread=new HandlerThread("pdmvOS-media",android.os.Process.THREAD_PRIORITY_DEFAULT);
            thread.start();worker=new Handler(thread.getLooper());
        }
        if(queued.compareAndSet(false,true))worker.post(()->{
            queued.set(false);Request latest=desired;
            try{apply(latest);}catch(RuntimeException failure){fail("player state changed");}
        });
    }
    private boolean current(){return applied!=null&&desired!=null&&applied.generation==desired.generation&&applied.id!=0;}
    private void report(int position,int duration,int ready,boolean playing){
        int token=applied.generation,id=applied.id;
        // Serialize delivery with receiver stop/start on UI. Native route IDs can
        // be reused after a restart; an old worker must not report into that route.
        main.post(()->{if(generation==token&&requestedSession==id)bridge.report(id,position,duration,ready,playing);});
    }
    private void publish(){snapshot=new Snapshot(applied.generation,state,width,height);}
    private void apply(Request next){
        Request previous=applied;
        if(previous==null||previous.generation!=next.generation){
            release();applied=next;attempts=0;lastPosition=lastDuration=resumePosition=0;width=height=0;
            state=next.id==0?AirPlayReceiver.IDLE:AirPlayReceiver.CONNECTING;publish();
        }else applied=next;
        if(next.id==0)return;
        if(previous!=null&&previous.revision!=next.revision)resumePosition=0;
        if(player!=null){
            if(attachedSurface!=next.surface){player.setVideoSurface(next.surface);attachedSurface=next.surface;}
            if(previous==null||previous.gain!=next.gain)player.setVolume(next.gain);
            if(prepared&&previous!=null&&previous.revision!=next.revision){resumePosition=0;seek(next.position);}
            applyRate();
        }
        startIfReady();
    }
    private void startIfReady(){
        if(!current()||retrying||state!=AirPlayReceiver.CONNECTING||player!=null
            ||applied.surface==null||!applied.surface.isValid())return;
        Uri location=Uri.parse(applied.url);
        if((!"http".equalsIgnoreCase(location.getScheme())&&!"https".equalsIgnoreCase(location.getScheme()))||location.getHost()==null){fail("unsupported media URL");return;}
        if(context==null){fail("media context unavailable");return;}
        try{
            DefaultHttpDataSource.Factory http=new DefaultHttpDataSource.Factory().setUserAgent("pdmvOS")
                .setConnectTimeoutMs(5000).setReadTimeoutMs(8000).setAllowCrossProtocolRedirects(false);
            DefaultMediaSourceFactory sources=new DefaultMediaSourceFactory(new DefaultDataSource.Factory(context,http))
                .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(2));
            DefaultLoadControl bufferingPolicy=new DefaultLoadControl.Builder()
                .setBufferDurationsMs(1500,8000,350,750).setTargetBufferBytes(32*1024*1024)
                .setPrioritizeTimeOverSizeThresholds(false).build();
            ExoPlayer next=new ExoPlayer.Builder(context).setLooper(worker.getLooper())
                .setRenderersFactory(new DefaultRenderersFactory(context).setEnableDecoderFallback(true))
                .setLoadControl(bufferingPolicy).setMediaSourceFactory(sources)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(),true)
                .setHandleAudioBecomingNoisy(true).build();
            player=next;next.setSeekParameters(SeekParameters.EXACT);
            next.setVideoSurface(applied.surface);attachedSurface=applied.surface;next.setVolume(applied.gain);
            next.addListener(new Player.Listener(){
                @Override public void onVideoSizeChanged(VideoSize size){
                    if(live(next)){width=Math.round(size.width*size.pixelWidthHeightRatio);height=size.height;publish();}
                }
                @Override public void onTracksChanged(Tracks tracks){if(live(next)&&prepared)audioReady(next);}
                @Override public void onRenderedFirstFrame(){
                    if(live(next)){worker.removeCallbacks(timeout);state=AirPlayReceiver.PLAYING;publish();}
                }
                @Override public void onIsPlayingChanged(boolean playing){
                    if(live(next)&&prepared){worker.removeCallbacks(progress);worker.post(progress);}
                }
                @Override public void onPlaybackStateChanged(int playback){
                    if(!live(next))return;
                    try{
                        if(playback==Player.STATE_BUFFERING){
                            buffering=true;bufferingSince=SystemClock.uptimeMillis();
                        }else if(playback==Player.STATE_READY){
                            prepared=true;buffering=false;
                            if(!initialSeekApplied){
                                initialSeekApplied=true;
                                if(resumePosition>0)seek(resumePosition);else if(applied.position!=0)seek(applied.position);
                                resumePosition=0;
                            }
                            audioReady(next);
                            if(!applied.play)worker.removeCallbacks(timeout);
                            applyRate();publish();worker.removeCallbacks(progress);worker.post(progress);
                        }else if(playback==Player.STATE_ENDED){
                            lastDuration=position(next.getDuration());report(lastDuration,lastDuration,0,false);
                            release();state=AirPlayReceiver.IDLE;publish();
                        }
                    }catch(RuntimeException failure){fail("media callback state changed");}
                }
                @Override public void onPlayerError(PlaybackException error){
                    if(!live(next))return;
                    int response=0;
                    for(Throwable cause=error;cause!=null;cause=cause.getCause())
                        if(cause instanceof HttpDataSource.InvalidResponseCodeException)response=((HttpDataSource.InvalidResponseCodeException)cause).responseCode;
                    recover(error.errorCode,response);
                }
            });
            next.setMediaItem(MediaItem.fromUri(applied.url));next.prepare();worker.postDelayed(timeout,START_TIMEOUT_MS);
        }catch(RuntimeException failure){fail("media open failed: "+failure.getClass().getSimpleName());}
    }
    private void audioReady(ExoPlayer candidate){
        // HLS can report 0x0 before video dimensions arrive. Wait for a real
        // first frame unless the prepared track list confirms audio-only media.
        boolean audio=false,video=false;
        for(Tracks.Group group:candidate.getCurrentTracks().getGroups()){
            audio|=group.getType()==C.TRACK_TYPE_AUDIO&&group.isSelected();
            video|=group.getType()==C.TRACK_TYPE_VIDEO;
        }
        if(audio&&!video){state=AirPlayReceiver.PLAYING;worker.removeCallbacks(timeout);publish();}
    }

    private void recover(int errorCode,int responseCode){
        MediaPlaybackPolicy.Failure kind=MediaPlaybackPolicy.Failure.OTHER;
        if(errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED)kind=MediaPlaybackPolicy.Failure.NETWORK;
        else if(errorCode==PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT)kind=MediaPlaybackPolicy.Failure.TIMEOUT;
        else if(errorCode==PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS)kind=MediaPlaybackPolicy.Failure.HTTP;
        else if(errorCode==PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW)kind=MediaPlaybackPolicy.Failure.LIVE_WINDOW;
        long delay=MediaPlaybackPolicy.retryDelay(attempts);
        if(current()&&MediaPlaybackPolicy.retryable(kind,responseCode)&&delay>=0){
            // A sliding HLS window has no stable zero timestamp. Rejoin its default
            // live position on the existing timeline instead of reopening at zero.
            if(kind==MediaPlaybackPolicy.Failure.LIVE_WINDOW&&player!=null){
                attempts++;player.seekToDefaultPosition();player.prepare();
                buffering=true;bufferingSince=SystemClock.uptimeMillis();
                state=AirPlayReceiver.CONNECTING;publish();report(lastPosition,lastDuration,2,false);
                worker.removeCallbacks(timeout);worker.postDelayed(timeout,START_TIMEOUT_MS);
                return;
            }
            attempts++;resumePosition=lastPosition;release();retrying=true;
            state=AirPlayReceiver.CONNECTING;publish();report(lastPosition,lastDuration,2,false);
            worker.postDelayed(retry,delay);Log.w("AirPlayReceiver","HTTP media retry "+attempts+" error="+errorCode+"/"+responseCode);
        }else fail("media error "+errorCode+"/"+responseCode);
    }
    private boolean live(ExoPlayer candidate){return player==candidate&&current();}
    private void seek(int encoded){
        long position=MediaPlaybackPolicy.seek(encoded,position(player.getDuration()));
        if(position>=0)player.seekTo(position);
    }
    private void applyRate(){
        if(!prepared||applied.play==playingRequested)return;
        if(applied.play){
            player.setPlayWhenReady(true);bufferingSince=SystemClock.uptimeMillis();if(state==AirPlayReceiver.CONNECTING){worker.removeCallbacks(timeout);worker.postDelayed(timeout,START_TIMEOUT_MS);}
        }else{player.setPlayWhenReady(false);worker.removeCallbacks(timeout);}
        playingRequested=applied.play;
    }
    private void fail(String reason){
        Log.w("AirPlayReceiver",reason);release();
        if(applied!=null){state=AirPlayReceiver.FAILED;publish();}
    }
    private void release(){
        worker.removeCallbacks(timeout);worker.removeCallbacks(retry);worker.removeCallbacks(progress);
        retrying=false;prepared=false;playingRequested=false;buffering=false;initialSeekApplied=false;attachedSurface=null;
        ExoPlayer old=player;player=null;
        if(old!=null)try{old.release();}catch(RuntimeException ignored){}
    }
}

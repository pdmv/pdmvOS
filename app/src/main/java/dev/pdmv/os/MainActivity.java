package dev.pdmv.os;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.ViewGroup;
import android.view.Gravity;
import android.widget.TextView;
import android.util.Log;
import java.text.SimpleDateFormat;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.HashMap;
import java.io.InputStream;
import android.graphics.drawable.BitmapDrawable;

/** Native TV launcher: cached glass, independent motion and source-anchored return transitions. */
public final class MainActivity extends Activity {
    private static final String TAG="pdmvOS";
    private static final int INSTALL_UPDATE_REQUEST=61;
    private UiSounds uiSounds;
    private SharedPreferences prefs,returnFeedback;
    private TileRepository catalog;
    private WallpaperStore wallpapers;
    private LauncherView view;
    private InstallTracker installTracker;
    private LauncherUpdate updater;
    private java.util.Map<String,InstallTracker.State> installStates=java.util.Collections.emptyMap();
    private boolean resumed,packageDirty,packageEventsRegistered;
    private final java.util.concurrent.ExecutorService maintenanceWorker=new java.util.concurrent.ThreadPoolExecutor(
        0,1,15,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.LinkedBlockingQueue<>(),
        task->new Thread(()->{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);task.run();},"pdmvOS-maintenance"));
    private final Runnable packageRefresh=()->{
        if(resumed&&view!=null){packageDirty=false;view.refreshPackages(true);view.applyInstallStates();}
    };
    private final android.content.BroadcastReceiver packageEvents=new android.content.BroadcastReceiver(){
        @Override public void onReceive(android.content.Context context,Intent intent){
            if(Intent.ACTION_PACKAGE_REMOVED.equals(intent.getAction())&&intent.getBooleanExtra(Intent.EXTRA_REPLACING,false))return;
            if(intent.getData()!=null&&getPackageName().equals(intent.getData().getSchemeSpecificPart()))return;
            packageDirty=true;
            if(resumed&&view!=null){view.handler.removeCallbacks(packageRefresh);view.handler.postDelayed(packageRefresh,50);}
        }
    };
    private void observePackages(){
        android.content.IntentFilter filter=new android.content.IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);filter.addAction(Intent.ACTION_PACKAGE_CHANGED);filter.addDataScheme("package");
        registerReceiver(packageEvents,filter);packageEventsRegistered=true;
        installTracker=new InstallTracker(this,new Handler(Looper.getMainLooper()),maintenanceWorker,new InstallTracker.Listener(){
            public void changed(java.util.Map<String,InstallTracker.State> states){
                installStates=states;if(resumed&&view!=null)view.applyInstallStates();
            }
            public void finished(String packageName,int sessionId,boolean success){
                if(success&&view!=null){Tile tile=catalog.lookup("app:"+packageName);
                    if(tile!=null&&!tile.retired&&tile.installSessionId==sessionId){tile.installCompleting=true;tile.installSweep.aim(1f);view.invalidate();}}
            }
        });
    }
    private Typeface regular, medium, semibold;
    
    private TvControls controls;
    private final HashMap<String,Drawable> solar=new HashMap<>();
    private final HashMap<String,Bitmap> solarBitmaps=new HashMap<>();
    private final HashMap<String,android.util.SparseArray<Bitmap>> solarSizes=new HashMap<>();
    private long solarInitialReadyMs,solarReadyMs;
    private void publishSolar(HashMap<String,Drawable> loaded,HashMap<String,Bitmap> rasterized,
                              HashMap<String,android.util.SparseArray<Bitmap>> sizes,boolean complete,long started){
        runOnUiThread(()->{
            if(isDestroyed())return;
            solar.putAll(loaded);solarBitmaps.putAll(rasterized);solarSizes.putAll(sizes);
            long elapsed=android.os.SystemClock.uptimeMillis()-started;
            if(complete)solarReadyMs=elapsed;else solarInitialReadyMs=elapsed;
            if(catalog!=null)for(Tile t:catalog.all)if(t.packageName==null)t.dispose();
            if(view!=null){
                view.headerStamp="";if(view.headerNode!=null)view.headerNode.invalidate();
                for(LauncherView.TileNode node:view.tileNodes.values())node.invalidate();
                view.scheduleArtworkWarmup();view.invalidateScene();
            }
        });
    }
    private void loadSolarAsync(){
        new Thread(()->{
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            long started=android.os.SystemClock.uptimeMillis();
            HashMap<String,Drawable> loaded=new HashMap<>(),renderers=new HashMap<>();
            HashMap<String,Bitmap> rasterized=new HashMap<>();
            HashMap<String,android.util.SparseArray<Bitmap>> initial=new HashMap<>();
            String[] names={"settings","input","info","check","plus","move","apps"};
            // Publish visible sizes first. Cold Home must not wait for every
            // animation/density variant before its header icons can appear.
            for(String name:names)try{
                int resource=switch(name){
                    case "settings"->R.drawable.solar_settings;case "input"->R.drawable.solar_input;
                    case "info"->R.drawable.solar_info;case "check"->R.drawable.solar_check;
                    case "plus"->R.drawable.solar_plus;case "move"->R.drawable.solar_move;
                    case "apps"->R.drawable.solar_apps;default->throw new IllegalArgumentException(name);
                };
                Drawable icon=getResources().getDrawable(resource,getTheme()).mutate();
                Drawable renderer=icon.getConstantState().newDrawable(getResources()).mutate();
                int edge=("settings".equals(name)||"input".equals(name))?29:"check".equals(name)?34:"plus".equals(name)?48:28;
                android.util.SparseArray<Bitmap> levels=new android.util.SparseArray<>();
                levels.put(edge,IconRasterizer.mask(renderer,edge*2));
                loaded.put(name,icon);renderers.put(name,renderer);initial.put(name,levels);
            }catch(Throwable error){Log.w(TAG,"Solar asset skipped: "+name,error);}
            publishSolar(loaded,rasterized,initial,false,started);
            HashMap<String,android.util.SparseArray<Bitmap>> sizes=new HashMap<>();
            HashMap<String,Bitmap> fullRasterized=new HashMap<>();
            for(String name:names)try{
                Drawable renderer=renderers.get(name);if(renderer==null)continue;
                // Do not mutate a SparseArray already published to the UI thread.
                android.util.SparseArray<Bitmap> levels=initial.get(name).clone();
                for(int edge:new int[]{96,64,48,34,32,29,28,24})if(levels.get(edge)==null)levels.put(edge,IconRasterizer.mask(renderer,edge*2));
                if("input".equals(name)||"settings".equals(name))for(int edge:new int[]{27,30,31,33})levels.put(edge,IconRasterizer.mask(renderer,edge*2));
                if("check".equals(name))for(int edge=4;edge<=36;edge+=2)if(levels.get(edge)==null)levels.put(edge,IconRasterizer.mask(renderer,edge*2));
                fullRasterized.put(name,IconRasterizer.rasterize(renderer,128));
                sizes.put(name,levels);
            }catch(Throwable error){Log.w(TAG,"Solar sizes skipped: "+name,error);}
            publishSolar(loaded,fullRasterized,sizes,true,started);
        },"pdmvOS-solar").start();
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Log.i(TAG,"startup.begin "+installedVersion());
        try{
            enterImmersiveMode();
            returnFeedback=getSharedPreferences("pdmvos_return_feedback",MODE_PRIVATE);
            uiSounds=new UiSounds(this);
            uiSounds.setReturnConsumedListener(()->returnFeedback.edit().remove("left_at").remove("boot").remove("boot_epoch").apply());
            prefs=getSharedPreferences("pdmvos_settings",MODE_PRIVATE);
            clearRemovedFeatures();
            controls=new TvControls(this);
            updater=new LauncherUpdate(this,prefs,()->{if(view!=null)view.onUpdateChanged();});
            // API 28 may have inconsistent shaping with some variable-font binaries.
            // Prefer static instances generated by tools/install-font.sh; fall back safely.
            try {
                regular=Typeface.createFromAsset(getAssets(),"fonts/google_sans_flex_regular.ttf");
                semibold=Typeface.createFromAsset(getAssets(),"fonts/google_sans_flex_semibold.ttf");
                Log.i(TAG,"typography.static_instances.ready");
            } catch(Throwable staticFontError) {
                try {
                    regular=Typeface.createFromAsset(getAssets(),"fonts/google_sans_flex.ttf");
                    semibold=Typeface.create(regular,Typeface.BOLD);
                    Log.w(TAG,"Static instances missing; using variable font on Android 9");
                } catch(Throwable fontError) {
                    Log.w(TAG,"Google Sans Flex unavailable; using Android sans",fontError);
                    regular=Typeface.create("sans-serif",Typeface.NORMAL);
                    semibold=Typeface.create("sans-serif-medium",Typeface.BOLD);
                }
            }
            if(regular==null)regular=Typeface.DEFAULT;
            if(semibold==null)semibold=Typeface.create(regular,Typeface.BOLD);

            try{medium=Typeface.createFromAsset(getAssets(),"fonts/google_sans_flex_medium.ttf");}
            catch(RuntimeException unavailable){medium=android.os.Build.VERSION.SDK_INT>=28?Typeface.create(regular,500,false):Typeface.create("sans-serif-medium",Typeface.NORMAL);}
            wallpapers=new WallpaperStore(this);
            // Wallpaper loading is asynchronous; the first frame may use
            // the lightweight gradient fallback rather than blocking Activity startup.
            wallpapers.start();
            Log.i(TAG,"startup.assets.deferred");

            catalog=new TileRepository(this,prefs);
            try{UiGeometry.assertInvariants();}
            catch(AssertionError geometryError){
                // Geometry is validated in tools/validate.sh. Never brick the TV Home if a
                // development invariant accidentally slips into a packaged build.
                Log.e(TAG,"Geometry invariant failed; continuing with safe layout",geometryError);
            }
            Log.i(TAG,"startup.catalog.ready count="+catalog.all.size());

            view=new LauncherView();
            observePackages();
            wallpapers.setListener(()->{ if(view!=null){ view.invalidatePreviewCache(); view.menuTextures.evictAll();view.headerStamp="";for(LauncherView.TileNode node:view.tileNodes.values())node.invalidate();view.invalidateScene(); } });
            setContentView(view);
            view.setFocusableInTouchMode(true);view.requestFocus();
            // Do expensive app-art rasterization only after Home has produced its first frame.
            view.scheduleArtworkWarmup();
            AirPlayReceiver receiver=AirPlayReceiver.getInstance();
            receiver.setListener(view::updateAirPlayState);
            view.post(()->{
                if(!isDestroyed())receiver.start(this,prefs.getInt("airplay_mode",AirPlayReceiver.MODE_ALL));
            });
            loadSolarAsync();
            Log.i(TAG,"startup.complete");
            handleWallpaperIntent(getIntent());
            if(Intent.ACTION_ALL_APPS.equals(getIntent().getAction()))view.requestApps();
        }catch(RuntimeException | LinkageError | AssertionError startupError){
            Log.e(TAG,"startup.failed",startupError);
            showStartupFallback(startupError);
        }
    }
    private void handleWallpaperIntent(Intent intent){
        if(intent==null||!WallpaperCommand.ACTION.equals(intent.getAction()))return;
        if(view!=null)view.showHomeFromSystem();
        WallpaperCommand.accept(this,wallpapers,intent,this::toast);
        // A consumed one-shot upload must not replay after Activity recreation.
        setIntent(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).setComponent(getComponentName()));
    }
    private void enterImmersiveMode(){
        if(android.os.Build.VERSION.SDK_INT>=30){
            getWindow().setDecorFitsSystemWindows(false);
            android.view.WindowInsetsController controller=getWindow().getDecorView().getWindowInsetsController();
            if(controller!=null){
                controller.hide(android.view.WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
            return;
        }
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }
    private void showStartupFallback(Throwable error){
        TextView recovery=new TextView(this);
        recovery.setBackgroundColor(0xff101014);
        recovery.setTextColor(0xfff5f5f7);
        recovery.setTextSize(20f);
        recovery.setGravity(Gravity.CENTER);
        recovery.setPadding(72,48,72,48);
        recovery.setText("pdmvOS không thể hoàn tất khởi động.\n\n"
            +error.getClass().getSimpleName()+"\n"
            +(error.getMessage()==null?"":error.getMessage())
            +"\n\nChạy tools/diagnose-start.sh trên Mac để lấy log chi tiết.");
        setContentView(recovery);
    }
    @Override public void onConfigurationChanged(Configuration c){super.onConfigurationChanged(c);}
    @Override public void onWindowFocusChanged(boolean focused){
        super.onWindowFocusChanged(focused);
        if(focused){enterImmersiveMode();if(view!=null){view.lastFrame=0L;view.deferReturnUntilVisible();view.invalidate();}}else if(view!=null)view.cancelHeldInput();
        if(uiSounds!=null)uiSounds.setHomeActive(focused&&resumed);
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);setIntent(intent);
        if(wallpapers!=null)handleWallpaperIntent(intent);
        if(view!=null&&Intent.ACTION_ALL_APPS.equals(intent.getAction()))view.requestApps();
        else if(view!=null&&Intent.ACTION_MAIN.equals(intent.getAction())&&intent.hasCategory(Intent.CATEGORY_HOME))view.showHomeFromSystem();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(view!=null&&view.airPlayDisplayVisible){
            if(event.getKeyCode()==KeyEvent.KEYCODE_BACK&&event.getAction()==KeyEvent.ACTION_UP&&!event.isCanceled())
                view.leaveAirPlayDisplay();
            return true;
        }
        if(view!=null&&event.getKeyCode()==KeyEvent.KEYCODE_ALL_APPS){
            if(event.getAction()==KeyEvent.ACTION_UP&&!event.isCanceled())view.requestApps();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    @Override public boolean dispatchTouchEvent(MotionEvent event){
        if(view!=null&&view.airPlayDisplayVisible)return true;
        return super.dispatchTouchEvent(event);
    }
    @Override public void onEnterAnimationComplete(){
        super.onEnterAnimationComplete();
        if(view!=null){
            view.returnWindowEntered=true;
            view.returnVisibleAt=android.os.SystemClock.uptimeMillis()+32;
            view.handler.postDelayed(view.returnWindowReady,32);
        }
    }
    @Override protected void onResume(){
        super.onResume();resumed=true;if(installTracker!=null)installTracker.setActive(true);if(view!=null)view.returnWindowEntered=false;if(uiSounds!=null)uiSounds.refreshPreference();
        // The origin is remembered across the external Activity. Do not merely
        // remove the launch surface: let it shrink to its matching tile on Home.
        if(view!=null){view.setRenderingActive(true);view.configureDisplay();view.onReturnToHome();view.resumePolling();view.invalidate();
            view.scheduleAirPlayEntranceFallback();
            // Package-manager and installer IPC must not block the first visible
            // frames while the app surface is shrinking back into its tile.
            view.handler.removeCallbacks(resumeMaintenance);
            view.handler.postDelayed(resumeMaintenance,800);
        }
        if(uiSounds!=null)uiSounds.setHomeActive(hasWindowFocus());
    }
    private final Runnable resumeMaintenance=new Runnable(){
        @Override public void run(){
            if(!resumed||view==null)return;
            if(view.motionWasActive||view.returningTile!=null||view.launchingTile!=null){view.handler.postDelayed(this,120);return;}
            view.requestControlRefresh();
            if(catalog!=null){view.refreshPackages(packageDirty);packageDirty=false;}
            if(installTracker!=null){installTracker.refresh();view.applyInstallStates();}
            optionalRecovery.run();
        }
    };
    private final Runnable optionalRecovery=new Runnable(){
        @Override public void run(){
            if(!resumed||view==null||wallpapers==null||isDestroyed())return;
            view.handler.removeCallbacks(this);
            if(view.motionWasActive||view.holdingOK||view.returningTile!=null||view.launchingTile!=null){view.handler.postDelayed(this,500);return;}
            wallpapers.restoreOptionalTransitions();
            long delay=wallpapers.optionalRecoveryDelayMillis();if(delay>0)view.handler.postDelayed(this,delay);
        }
    };
    @Override protected void onPause(){
        if(view!=null){view.handler.removeCallbacks(resumeMaintenance);view.handler.removeCallbacks(optionalRecovery);}
        resumed=false;if(installTracker!=null)installTracker.setActive(false);if(uiSounds!=null)uiSounds.setHomeActive(false);
        if(view!=null){view.pausePolling();view.onLeaveForExternalApp();view.setRenderingActive(false);}
        super.onPause();
    }
    private int currentBoot(){
        try{return Settings.Global.getInt(getContentResolver(),Settings.Global.BOOT_COUNT,-1);}
        catch(RuntimeException unavailable){return -1;}
    }
    private void saveReturnFeedback(Tile origin){
        if(returnFeedback==null)return;
        boolean pending=returnFeedback.contains("left_at");
        long elapsed=android.os.SystemClock.elapsedRealtime();
        SharedPreferences.Editor saved=returnFeedback.edit().putLong("left_at",elapsed).putInt("boot",currentBoot())
            .putLong("boot_epoch",System.currentTimeMillis()-elapsed);
        if(origin!=null){
            saved.putString("origin_id",origin.id).putInt("origin_row",view.gridFirstRow)
                .putBoolean("origin_drawer",view.lastExternalInDrawer).putBoolean("origin_dock",view.lastExternalDock);
        }else if(!pending)saved.remove("origin_id").remove("origin_row").remove("origin_drawer").remove("origin_dock");
        saved.apply();
    }
    @Override protected void onStop(){
        super.onStop();
        android.os.PowerManager power=(android.os.PowerManager)getSystemService(POWER_SERVICE);
        if(!isFinishing()&&!isChangingConfigurations()&&power!=null&&power.isInteractive())
            saveReturnFeedback(view!=null&&view.externalLaunchInProgress?view.lastExternalTile:null);
    }
    private boolean pendingReturnFeedback(){
        if(returnFeedback==null||!returnFeedback.contains("left_at"))return false;
        long left=returnFeedback.getLong("left_at",-1),now=android.os.SystemClock.elapsedRealtime();
        int boot=currentBoot(),saved=returnFeedback.getInt("boot",-1);
        boolean sameBoot=boot>=0&&saved>=0?boot==saved:
            Math.abs((System.currentTimeMillis()-now)-returnFeedback.getLong("boot_epoch",0))<120000;
        if(left>=0&&now>=left&&sameBoot)return true;
        returnFeedback.edit().clear().apply();return false;
    }
    @Override public void onTrimMemory(int level){
        super.onTrimMemory(level);
        if(level>=android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND||level==android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW||level==android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL){
            trimOptionalResources();
        }
    }
    @Override public void onLowMemory(){
        super.onLowMemory();trimOptionalResources();
    }
    private void trimOptionalResources(){
        if(wallpapers!=null)wallpapers.trimOptionalMemory();
        if(view!=null){
            view.menuTextures.evictAll();view.textTextures.evictAll();view.squircleCache.clear();
            view.normalizedTexts.evictAll();view.fittedTexts.evictAll();view.clockMetrics.evictAll();
            maintenanceWorker.execute(view.artworkMasker::clear);
            ++view.previewEpoch;view.handler.removeCallbacks(view.focusedPreparation);
            if(view.dialogAction==null&&!view.dialogReveal.busy()){
                view.dialogBackdropEpoch++;view.dialogBackdropFine=false;view.dialogBackdrop=null;view.dialogBackdropArea=null;view.dialogBackdropKey=Long.MIN_VALUE;
            }
            if(view.returningTile==null&&view.launchingTile==null){
                view.morphTexture=null;view.morphTextureSource=null;view.morphBitmap=null;view.morphShader=null;
            }
            view.invalidateToastBackdrop();view.glassMaterials.trimMemory();view.invalidateScene();
        }
        if(resumed&&view!=null){
            view.handler.removeCallbacks(resumeMaintenance);view.handler.removeCallbacks(optionalRecovery);view.handler.postDelayed(resumeMaintenance,3000);
        }
    }
    @Override public void dump(String prefix,java.io.FileDescriptor fd,java.io.PrintWriter writer,String[] args){
        super.dump(prefix,fd,writer,args);
        if(view==null)return;
        if(args!=null&&java.util.Arrays.asList(args).contains("pacing-reset"))view.resetPacing();
        writer.printf(Locale.ROOT,"%spdmvOS.state resumed=%b page=%d dock=%d/%d grid=%d/%d drawer=%.4f drawer_target=%.4f menu=%b closing_menu=%b launching=%b returning=%b pending_launch=%b active=%b wallpaper_frames=%b%n",
            prefix,resumed,view.page,view.dockFocus,catalog.dock.size(),view.gridFocus,catalog.grid.size(),
            view.drawer.value,view.drawer.target,view.menu!=null,view.closingMenu!=null,
            view.launchingTile!=null,view.returningTile!=null,view.pendingLaunch!=null,view.motionWasActive,
            wallpapers!=null&&wallpapers.optionalTransitionsReady());
        writer.printf(Locale.ROOT,"%spdmvOS.focus target=%s dialog=%s wifi=%d drawer_dock=%b%n",
            prefix,view.focusSoundTarget(),view.dialogAction==null?"":view.dialogTitle,controls.wifi,view.focusDrawerDock);
        if(updater!=null)writer.printf(Locale.ROOT,"%spdmvOS.update state=%s version=%s progress=%d%n",
            prefix,updater.state(),updater.version(),updater.progress());
        int count=(int)Math.min(view.pacingSamples,view.pacingIntervals.length);
        if(count==0){writer.println(prefix+"pdmvOS.pacing samples=0");return;}
        long[] intervals=java.util.Arrays.copyOf(view.pacingIntervals,count);java.util.Arrays.sort(intervals);
        writer.printf(Locale.ROOT,"%spdmvOS.pacing samples=%d p50_ms=%.3f p95_ms=%.3f over_25ms=%d scene_draws=%d%n",
            prefix,view.pacingSamples,intervals[(count-1)/2]/1e6,
            intervals[(int)Math.ceil(count*.95)-1]/1e6,view.pacingMisses,view.sceneDrawCount);
    }
    @Override protected void onDestroy(){
        resumed=false;
        AirPlayReceiver.getInstance().setListener(null);
        if(view!=null)view.detach();
        AirPlayReceiver.getInstance().stop();
        if(uiSounds!=null)uiSounds.close();
        if(packageEventsRegistered){unregisterReceiver(packageEvents);packageEventsRegistered=false;}
        if(installTracker!=null)installTracker.close();
        if(updater!=null)updater.close();
        maintenanceWorker.shutdownNow();
        if(wallpapers!=null)wallpapers.close();
        super.onDestroy();
    }
    private void open(Tile tile){
        if(tile==null)return;
        if(tile.installPlaceholder){toast("Ứng dụng đang được cài đặt");return;}
        if(tile.isEmpty()){view.choosePinSlot();return;}
        if(view!=null && view.queueExternalLaunch(tile,()->openImmediately(tile)))return;
        openImmediately(tile);
    }
    private void openImmediately(Tile tile){
        try{
            Intent launch=tile.launchIntent==null?getPackageManager().getLeanbackLaunchIntentForPackage(tile.packageName):new Intent(tile.launchIntent);
            if(launch==null)launch=getPackageManager().getLaunchIntentForPackage(tile.packageName);
            if(launch==null)throw new ActivityNotFoundException(tile.label);
            try{startActivity(launch);}
            catch(ActivityNotFoundException staleComponent){
                if(tile.launchIntent==null)throw staleComponent;
                Intent current=getPackageManager().getLeanbackLaunchIntentForPackage(tile.packageName);
                if(current==null)current=getPackageManager().getLaunchIntentForPackage(tile.packageName);
                if(current==null)throw staleComponent;
                tile.launchIntent=new Intent(current);startActivity(current);
            }
            // Our source tile has already expanded to the handoff endpoint.
            // Apply the transition override immediately after startActivity;
            // doing this only on a later resume misses Android's launch transition.
            if(view!=null&&view.externalLaunchInProgress)overridePendingTransition(0,0);
            saveReturnFeedback(tile);
            if(uiSounds!=null){uiSounds.setHomeActive(false);uiSounds.openApp();}
        }catch(Exception e){
            if(view!=null){view.externalLaunchInProgress=false;view.lastExternalTile=null;view.resetLaunchMotion();}
            toast("Không thể mở "+tile.label);
        }
    }
    private String installedVersion(){
        try{
            android.content.pm.PackageInfo info=getPackageManager().getPackageInfo(getPackageName(),0);
            long code=android.os.Build.VERSION.SDK_INT>=28?info.getLongVersionCode():info.versionCode;
            return "pdmvOS "+info.versionName+" · Build "+code;
        }catch(android.content.pm.PackageManager.NameNotFoundException unavailable){return "pdmvOS";}
    }
    private void installLauncherUpdate(){
        if(!getPackageManager().canRequestPackageInstalls()){
            launchSystem(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:"+getPackageName())),
                "Mở Cài đặt TV và cho phép pdmvOS cài ứng dụng từ nguồn này");
            return;
        }
        if(view==null)return;
        int dismissals=view.dialogDismissals;
        updater.prepareInstall(uri->{
            if(!resumed||!hasWindowFocus()||view.dialogDismissals!=dismissals||!view.updateDialog)return;
            Intent install=new Intent(Intent.ACTION_INSTALL_PACKAGE,uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .putExtra(Intent.EXTRA_RETURN_RESULT,true);
            try{
                startActivityForResult(install,INSTALL_UPDATE_REQUEST);
                view.dismissDialog();
                updater.installerOpened();
            }catch(RuntimeException error){
                toast("Không mở được trình cài đặt Android");
            }
        });
        view.renderUpdateDialog();
    }
    @Override protected void onActivityResult(int requestCode,int resultCode,Intent data){
        super.onActivityResult(requestCode,resultCode,data);
        if(requestCode!=INSTALL_UPDATE_REQUEST||updater==null)return;
        updater.installerClosed();
        if(resultCode==RESULT_CANCELED)toast("Đã hủy cài đặt. Bạn có thể mở mục cập nhật để thử lại.");
        else if(resultCode!=RESULT_OK)toast("Android không cài được bản cập nhật. Hãy thử lại.");
    }
    private void systemSettings(){
        try{startActivity(new Intent(Settings.ACTION_SETTINGS));}
        catch(Exception e){toast("Không mở được cài đặt Android TV");}
    }
    private void appInfo(Tile tile){
        if(tile.packageName==null){toast("Không có thông tin cho lối tắt này");return;}
        try{startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:"+tile.packageName)));}
        catch(Exception e){toast("Không mở được thông tin ứng dụng");}
    }
    private void uninstall(Tile tile){
        if(tile==null || !tile.uninstallable || tile.packageName==null)return;
        try{startActivity(new Intent(Intent.ACTION_DELETE,Uri.parse("package:"+tile.packageName)));}
        catch(ActivityNotFoundException error){toast("TV không cung cấp trình gỡ cài đặt");}
    }
    private void toast(String s){if(view!=null)view.showToast(s);}
    private static final int WIFI_SCAN_PERMISSION=9401;
    @Override public void onRequestPermissionsResult(int request,String[] permissions,int[] grants){
        super.onRequestPermissionsResult(request,permissions,grants);
        if(request==WIFI_SCAN_PERMISSION&&view!=null&&view.wifiMenuOpen()){
            view.wifiScanDirty=true;
            view.requestWifiScan(false);
        }
    }
    private void launchSystem(Intent intent,String failure){
        try{startActivity(intent);}catch(RuntimeException error){toast(failure);}
    }
    private void clearRemovedFeatures(){
        Intent old=new Intent().setComponent(new android.content.ComponentName(this,"dev.pdmv.os.SleepTimer"));
        android.app.PendingIntent alarm=android.app.PendingIntent.getBroadcast(this,31,old,android.app.PendingIntent.FLAG_NO_CREATE|android.app.PendingIntent.FLAG_IMMUTABLE);
        if(alarm!=null){((android.app.AlarmManager)getSystemService(ALARM_SERVICE)).cancel(alarm);alarm.cancel();}
        prefs.edit().remove("sleep_deadline").remove("sleep_wall").remove("sleep_boot").remove("theme").remove("hidden").apply();
    }

    private final class LauncherView extends NativeSurfaceView {
        private final AmbientBackground ambientBackground=new AmbientBackground();
        private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
        private final RectF bounds=new RectF();
        private final Rect wallpaperSource=new Rect();
        private final RectF wallpaperDestination=new RectF(0,0,UiGeometry.WIDTH,UiGeometry.HEIGHT);
        private final Paint artworkMaskPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final Path clip=new Path();
        private final Handler handler=new Handler(Looper.getMainLooper());
        
        private final SpringValue drawer=new SpringValue(0f,MotionProfile.DRAWER_OPEN_K,MotionProfile.DRAWER_OPEN_D);
        private final SpringValue gridScroll=new SpringValue(0f,MotionProfile.SCROLL_K,MotionProfile.SCROLL_D);
        
        private final SpringValue tilePress=new SpringValue(0f,MotionProfile.PRESS_IN_K,MotionProfile.PRESS_IN_D);
        private final SpringValue press=new SpringValue(0f,MotionProfile.PRESS_IN_K,MotionProfile.PRESS_IN_D);
        private final SpringValue headerFocusAnim=new SpringValue(0f,MotionProfile.HEADER_IN_K,MotionProfile.HEADER_IN_D);
        private final SpringValue menuReveal=new SpringValue(0f,MotionProfile.MENU_OPEN_K,MotionProfile.MENU_OPEN_D);
        // Directional highlight provides a subtle tvOS-like sense of material depth,
        // without perpetual idle animation or costly per-frame bitmap composition.
        private final FocusDepth focusDepth=new FocusDepth();
        private final RadialGradient focusHighlight=new RadialGradient(255f,70f,515f,
            new int[]{0x2bffffff,0x0cffffff,0x00ffffff},
            new float[]{0f,.46f,1f},Shader.TileMode.CLAMP);
        private final Matrix highlightMatrix=new Matrix();
        private final SpringValue menuContent=new SpringValue(0f,720f,52f);
        private final SpringValue menuSelection=new SpringValue(0f,MotionProfile.MENU_SELECTION_K,MotionProfile.MENU_SELECTION_D);
        private final SpringValue menuRowEmphasis=new SpringValue(0f,440f,42f);
        private final SpringValue inputMenuChange=new SpringValue(1f,360f,30f);
        private final RectF inputMenuOrigin=new RectF();
        private Menu inputMenuOutgoing;
        private AirPlaySurface airPlaySurface;
        private View airPlayMatte;
        private boolean airPlayDisplayVisible,airPlayFrameVisible;
        private boolean airPlayFrameReady,airPlayReturningFromApp;
        private long airPlayEntranceDeadline;
        private final Runnable airPlayEntranceFallback=()->invalidate();
        private int airPlaySession;
        private int airPlayWidth=1920,airPlayHeight=1080;
        private android.net.wifi.WifiManager.WifiLock airPlayWifiLock;
        private static final float TOAST_TOP=946f;
        private final SpringValue launchReveal=new SpringValue(0f,MotionProfile.LAUNCH_K,MotionProfile.LAUNCH_D);
        // A shared progress spring drives backdrop dimming, position and scale together
        // when a third-party application hands control back to pdmvOS.
        private final SpringValue returnReveal=new SpringValue(0f,MotionProfile.RETURN_K,MotionProfile.RETURN_D);
        private Tile returningTile, lastExternalTile;
        private boolean returnWaiting,returnWindowEntered;
        private int returnDraws;
        private long returnWaitingSince,returnVisibleAt;
        private final Runnable returnReadyTimeout=()->invalidate(),returnWindowReady=()->invalidate(),returnEntryFallback=()->invalidate();
        private float lastExternalCx,lastExternalCy;
        private boolean lastExternalDock,lastExternalInDrawer,leftForExternalApp,externalLaunchInProgress;
        private boolean appsRequested,appsNeedsHome;
        private Tile launchingTile;
        private Runnable pendingLaunch;
        private boolean launchDispatched;
        // Context-driven focus transitions: outgoing/incoming scale springs run in
        // parallel, retain velocities, and never get reconfigured on every frame.
        private final FocusMotion tileFocus=new FocusMotion(
            MotionProfile.FOCUS_IN_K,MotionProfile.FOCUS_IN_D,
            MotionProfile.FOCUS_OUT_K,MotionProfile.FOCUS_OUT_D,
            MotionProfile.FOCUS_ENTER_VELOCITY,MotionProfile.FOCUS_LEAVE_VELOCITY);
        private final FocusMotion labelFocus=new FocusMotion(
            MotionProfile.LABEL_IN_K,MotionProfile.LABEL_IN_D,
            MotionProfile.LABEL_OUT_K,MotionProfile.LABEL_OUT_D,
            MotionProfile.LABEL_ENTER_VELOCITY,MotionProfile.LABEL_LEAVE_VELOCITY);
        private int page=0; // 0 home, 1 application drawer
        private int dockFocus=0, gridFocus=0, headerSelection=3, gridFirstRow=0;
        private boolean focusDrawerDock=false,focusHeader=false;
        private int replaceSlot=-1;
        private Menu menu, closingMenu;
        private final java.util.LinkedHashMap<String,Path> squircleCache=new java.util.LinkedHashMap<String,Path>(96, .75f, true){
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<String,Path> eldest){
                return size()>96;
            }
        };
        private final android.text.TextPaint measurePaint=new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private String clockCache="";
        private boolean moveMode, moveDock;
        private boolean pressStartedInMenu, pressStartedInDialog;
        private boolean holdingOK, longPressed;
        private float canvasScale=1f,canvasLeft=0f,canvasTop=0f;
        private static final float MENU_WIDTH=440f, MENU_PAD=UiGeometry.POPUP_PADDING, MENU_ROW=UiGeometry.POPUP_PITCH;
        private static final float MENU_HEADER=UiGeometry.POPUP_HEADER, MENU_ITEM_HEIGHT=UiGeometry.POPUP_ROW_HEIGHT;
        private Bitmap previewCache;
        private Throwable renderFailure;
        private long lastFrame=0L;
        private boolean motionWasActive;
        private boolean canHoldHeaderOrTile(){return menu==null||(focusHeader&&menu.sourceHeader==0&&menu.selected<0);}
        private final Runnable holdAction=()->{
            if(holdingOK&&canHoldHeaderOrTile()){
                longPressed=true;
                if(menu!=null)closeMenu();
                if(focusHeader)headerHold();else openTileMenu();
            }
        };
        private final Runnable clockTick=new Runnable(){
            @Override public void run(){
                if(!resumed)return;
                String next=formatClock(new Date());
                if(!next.equals(clockCache)){clockCache=next;invalidatePreviewCache();invalidate();}
                long now=System.currentTimeMillis();
                long delay=Math.max(500L,60_000L-(now%60_000L)+25L);
                handler.postDelayed(this,Math.min(delay,10_000L));
            }
        };
        LauncherView(){
            super(MainActivity.this);
            artworkMaskPaint.setColor(Color.WHITE);
            artworkMaskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
            // Scene and popup own separate HWUI render nodes.
            setFocusable(true);
            // Polling begins in onResume and stops while another app owns the screen.
            clockCache=formatClock(new Date());
        }
        void resumePolling(){
            pausePolling();
            android.content.IntentFilter wifiEvents=new android.content.IntentFilter(android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION);
            wifiEvents.addAction(android.net.wifi.WifiManager.SUPPLICANT_STATE_CHANGED_ACTION);
            if(android.os.Build.VERSION.SDK_INT>=33)registerReceiver(wifiEventsReceiver,wifiEvents,Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(wifiEventsReceiver,wifiEvents);
            wifiEventsRegistered=true;
            clockTick.run();
            handler.postDelayed(statusTick,1000);
            handler.postDelayed(focusedPreparation,700);
            if(artworkWarmScheduled)postOnAnimation(artworkStep);
            if(menuWarmCursor<COMMON_MENU_LABELS.length+catalog.dock.size())postOnAnimation(menuWarmup);
        }
        void pausePolling(){
            if(wifiEventsRegistered){unregisterReceiver(wifiEventsReceiver);wifiEventsRegistered=false;}
            handler.removeCallbacks(clockTick);
            handler.removeCallbacks(statusTick);
            handler.removeCallbacks(wifiSpinnerTick);removeCallbacks(wifiSpinnerTick);
            handler.removeCallbacks(focusedPreparation);
            removeCallbacks(menuWarmup);handler.removeCallbacks(menuWarmup);
            removeCallbacks(artworkStep);
            handler.removeCallbacks(artworkStep);
        }
        void detach(){
            closeAirPlayDisplay();
            toastWorkerClosed=true;invalidateToastBackdrop();if(toastWorker!=null)toastWorker.shutdownNow();
            handler.removeCallbacksAndMessages(null);
            artworkWarmScheduled=false;
            removeCallbacks(artworkStep);
            removeCallbacks(menuWarmup);
            invalidatePreviewCache();
        }
        private int fg(){return 0xfff5f5f7;}
        private int secondary(){return 0xffd4d9e1;}
        private int row(){return 0x24ffffff;}
        private int stroke(){return 0x50ffffff;}
        private static final int DIALOG_ACTION_BLUE=AppleColors.BLUE;
        private int accent(){return 0xff70b8ff;}
        private final GlassMaterial glassMaterials=new GlassMaterial(wallpapers,(canvas,x,y,w,h,r,p)->drawSquircle(canvas,x,y,w,h,r,p),(w,h,r)->{
            if(r>=Math.min(w,h)/2f){Path path=new Path();path.addRoundRect(0,0,w,h,r,r,Path.Direction.CW);return path;}
            return squirclePath(w,h,r);
        });
        private void glass(Canvas c,float x,float y,float w,float h,float radius){material(c,x,y,w,h,radius,0);}
        private void drawGlassMaterial(Canvas c,Bitmap bitmap,float x,float y,float w,float h,float radius){material(c,x,y,w,h,radius,0);}
        private void material(Canvas c,float x,float y,float w,float h,float radius,int level){materialAt(c,x,y,w,h,radius,level,0,0);}
        private void materialAt(Canvas c,float x,float y,float w,float h,float radius,int level,float sampleX,float sampleY){
            glassMaterials.draw(c,x,y,w,h,radius,level,sampleX,sampleY);
        }
        // Focus is conveyed by size, not by a large blurry halo. The surrounding glass
        // already supplies contrast and the previous shadow asset caused GPU overdraw.
        private void roundMask(Canvas c,float x,float y,float w,float h,float radius){
            // DST_IN on an isolated layer produces anti-aliased coverage on API 28, unlike
            // hardware clipPath which can quantize edges during rotation and size changes.
            c.drawRoundRect(x,y,x+w,y+h,radius,radius,artworkMaskPaint);
        }
        private void drawSolar(Canvas c,String name,float cx,float cy,float size,int tint){
            Bitmap image=solarBitmaps.get(name);
            android.util.SparseArray<Bitmap> levels=solarSizes.get(name);
            if(levels!=null){
                // Include local Canvas transforms (focus, popup reveal and 2x tile preparation).
                c.getMatrix(solarTransform);solarTransform.getValues(solarTransformValues);
                float sx=(float)Math.hypot(solarTransformValues[0],solarTransformValues[3]);
                float sy=(float)Math.hypot(solarTransformValues[1],solarTransformValues[4]);
                int wanted=Math.max(1,(int)Math.ceil(size*Math.max(sx,sy)));
                int index=levels.indexOfKey(wanted);if(index<0)index=Math.min(levels.size()-1,~index);
                image=levels.valueAt(index);
            }
            if(image!=null){
                int rgb=0xff000000|(tint&0xffffff),alpha=Color.alpha(tint);
                android.graphics.ColorFilter filter=null;
                if(rgb!=Color.WHITE){filter=solarTints.get(rgb);if(filter==null){filter=new PorterDuffColorFilter(rgb,PorterDuff.Mode.SRC_IN);if(solarTints.size()>=32)solarTints.clear();solarTints.put(rgb,filter);}}
                solarPaint.setColor(Color.WHITE);solarPaint.setColorFilter(filter);solarPaint.setAlpha(Math.round(alpha*alpha/255f));
                solarBounds.set(cx-size/2f,cy-size/2f,cx+size/2f,cy+size/2f);c.drawBitmap(image,null,solarBounds,solarPaint);return;
            }
            Drawable icon=solar.get(name);if(icon==null)return;
            int save=c.save();c.translate(cx-size/2,cy-size/2);
            icon.setBounds(0,0,Math.round(size),Math.round(size));icon.setTint(tint);icon.setAlpha(Color.alpha(tint));icon.draw(c);
            c.restoreToCount(save);
        }
        private final Paint solarPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private final RectF solarBounds=new RectF();
        private final Matrix solarTransform=new Matrix();
        private final float[] solarTransformValues=new float[9];
        private final HashMap<Integer,android.graphics.ColorFilter> solarTints=new HashMap<>();
        private float ease(float t){t=UiGeometry.clamp(t,0,1);return t*t*(3-2*t);}
        /** Cached continuous-corner superellipse. Exponent 3.8 and generous radii
         * preserve the rounded tvOS character on landscape app tiles. The special
         * capsule case is a circular-end pill, not a square-ish superellipse.
         * Cache paths by raster size and scale to the exact floating canvas bounds. */
        private final float[] squircleVertices=new float[266];
        private Path squirclePath(float w,float h,float r){
            int iw=Math.max(1,Math.round(w)), ih=Math.max(1,Math.round(h));
            int ir=Math.max(0,Math.round(Math.min(r,Math.min(iw,ih)*.5f)));
            String key=iw+"x"+ih+"r"+ir;
            Path cached=squircleCache.get(key);if(cached!=null)return cached;
            UiGeometry.squircleVertices(0f,0f,iw,ih,ir,3.05f,squircleVertices);
            Path p=new Path();p.moveTo(squircleVertices[0],squircleVertices[1]);
            for(int i=2;i<266;i+=2)p.lineTo(squircleVertices[i],squircleVertices[i+1]);
            p.close();squircleCache.put(key,p);return p;
        }
        private void drawSquircle(Canvas c,float x,float y,float w,float h,float r,Paint p){
            if(w<=0 || h<=0)return;
            // A capsule must have circular ends; n>2 superellipses become squarish at h/2.
            if(r>=Math.min(w,h)*.5f-0.25f){
                float capsuleRadius=Math.min(w,h)*.5f;
                c.drawRoundRect(x,y,x+w,y+h,capsuleRadius,capsuleRadius,p);
                return;
            }
            // Quantize only the cached path, never the rendered bounds. Smooth floating
            // transforms prevent the edge from snapping between pixels during animation.
            int iw=Math.max(1,Math.round(w)),ih=Math.max(1,Math.round(h));
            int save=c.save();c.translate(x,y);c.scale(w/iw,h/ih);
            c.drawPath(squirclePath(w,h,r),p);c.restoreToCount(save);
        }
        private void rect(Canvas c,float x,float y,float w,float h,float r,int color){
            paint.reset();paint.setAntiAlias(true);paint.setDither(true);paint.setColor(color);paint.setStyle(Paint.Style.FILL);
            if(r<=0)c.drawRect(x,y,x+w,y+h,paint);else drawSquircle(c,x,y,w,h,r,paint);
        }
        private void line(Canvas c,float x,float y,float w,float h,float radius,int color,float width){
            paint.reset();paint.setAntiAlias(true);paint.setDither(true);paint.setColor(color);paint.setStrokeWidth(width);
            paint.setStyle(Paint.Style.STROKE);drawSquircle(c,x,y,w,h,radius,paint);
            paint.setStyle(Paint.Style.FILL);
        }
        private float trackingFor(float size){
            // Static Google Sans Flex already contains its intended kerning/spacing.
            // Artificial tracking in the previous version caused conspicuously loose text.
            return 0f;
        }
        private final Locale textLocale=new Locale("vi","VN");
        private final android.util.LruCache<String,String> normalizedTexts=new android.util.LruCache<>(256);
        private final android.util.LruCache<String,String> fittedTexts=new android.util.LruCache<>(256);
        private String normalizedText(String value){
            if(value==null)return "";
            String cached=normalizedTexts.get(value);
            if(cached==null){cached=Normalizer.normalize(value,Normalizer.Form.NFC);normalizedTexts.put(value,cached);}
            return cached;
        }
        private String fittedText(String value,float size,boolean bold,float maxWidth){
            String normalized=normalizedText(value);
            String key=Float.floatToIntBits(size)+":"+bold+":"+(buttonTextDepth>0)+":"+Float.floatToIntBits(maxWidth)+":"+normalized;
            String cached=fittedTexts.get(key);
            if(cached==null){
                configureTextPaint(measurePaint,size,bold);
                cached=android.text.TextUtils.ellipsize(normalized,measurePaint,maxWidth,android.text.TextUtils.TruncateAt.END).toString();
                fittedTexts.put(key,cached);
            }
            return cached;
        }
        private int buttonTextDepth;
        private void configureTextPaint(Paint target,float size,boolean bold){
            target.reset();target.setAntiAlias(true);target.setSubpixelText(true);target.setDither(true);
            target.setHinting(Paint.HINTING_OFF);target.setLinearText(true);
            target.setTextLocale(textLocale);
            target.setTypeface(bold?semibold:buttonTextDepth>0?medium:regular);target.setFakeBoldText(false);target.setTextSize(size);target.setTextScaleX(1f);
            // Supported on every API in minSdk; preserve graceful vendor fallback.
            try{target.setLetterSpacing(trackingFor(size));}
            catch(RuntimeException typographyError){Log.w(TAG,"letterSpacing unsupported",typographyError);}
        }
        private float textOpacity=1f;
        private void text(Canvas c,String value,float x,float y,float size,int color,boolean bold,Paint.Align align){
            configureTextPaint(paint,size,bold);paint.setColor(color);paint.setAlpha(Math.round(Color.alpha(color)*textOpacity));paint.setTextAlign(align);
            c.drawText(normalizedText(value),x,y,paint);
        }
        private void clipped(Canvas c,float x,float y,float w,float h,float radius){
            clip.reset();bounds.set(x,y,x+w,y+h);
            clip.addRoundRect(bounds,radius,radius,Path.Direction.CW);
            c.clipPath(clip);
        }
        private final int[] cropScratch=new int[4];
        private final float[] rectScratch=new float[4];
        private void image(Canvas c,Bitmap bmp){image(c,bmp,1f);}
        private void image(Canvas c,Bitmap bmp,float opacity){
            if(bmp==null)return;
            ArtworkLayout.centerCropRect(bmp.getWidth(),bmp.getHeight(),UiGeometry.WIDTH,UiGeometry.HEIGHT,cropScratch);
            paint.reset();paint.setAlpha(Math.round(255*opacity));paint.setFilterBitmap(true);paint.setAntiAlias(true);paint.setColor(0xffffffff);
            wallpaperSource.set(cropScratch[0],cropScratch[1],cropScratch[2],cropScratch[3]);
            c.drawBitmap(bmp,wallpaperSource,wallpaperDestination,paint);
        }
        private void wallpaper(Canvas c){
            float blur=UiGeometry.clamp(listBlur.value,0,1);
            Bitmap transition=wallpapers.transition(blur);if(transition!=null){image(c,transition);return;}
            if(blur>=.999f&&wallpapers.frost(2)!=null){image(c,wallpapers.frost(2));return;}
            if(wallpapers.full()!=null)image(c,wallpapers.full());else{c.drawColor(0xff121215);ambientBackground.draw(c,false);}
            blurScreen(c,blur);
        }
        private final SpringValue listBlur=new SpringValue(0f,110f,22f);
        private void blurScreen(Canvas c,float alpha){
            if(alpha>.002f)image(c,wallpapers.frost(2),UiGeometry.clamp(alpha,0,1));
        }
        private final SpringValue startupReveal=new SpringValue(0f,360f,30f);
        private final DrawerFlow drawerFlow=new DrawerFlow();
        private final SpringValue dockSpring=drawerFlow.dock;
        private boolean startupStarted;
        private float startupWait;
        private float dockRecoil(){return UiGeometry.dockTop(dockSpring.value)-UiGeometry.dockTop(drawer.value);}
        private float docTop(){return UiGeometry.dockTop(dockSpring.value)+12f*(1f-UiGeometry.clamp(dockSpring.value,0f,1f))+260f*(1f-startupReveal.value);}
        private float rowOffset(int row){return UiGeometry.gridTransitionOffset(drawerFlow.rowProgress(row-gridScroll.value));}
        private float gridClipTop(){return docTop()+UiGeometry.DOCK_PADDING+UiGeometry.TILE_MAX_HEIGHT+12f;}
        private boolean updateMenuSelection(float dt){
            return menuSelection.update(dt);
        }
        private float tileWidth(boolean focused){return UiGeometry.TILE_IDLE_WIDTH + (UiGeometry.TILE_MAX_WIDTH-UiGeometry.TILE_IDLE_WIDTH)*(focused?1:0);}
        private float tileHeight(boolean focused){return UiGeometry.TILE_IDLE_HEIGHT + (UiGeometry.TILE_MAX_HEIGHT-UiGeometry.TILE_IDLE_HEIGHT)*(focused?1:0);}
        private final long[] pacingIntervals=new long[4096];
        private long pacingSamples;
        private long pacingMisses;
        private void resetPacing(){pacingSamples=0;pacingMisses=0;}
        private void frame(long now){
            if(motionWasActive && lastFrame>0){
                long interval=now-lastFrame;
                pacingIntervals[(int)(pacingSamples++%pacingIntervals.length)]=interval;
                if(interval>FrameTiming.budgetNanos(refreshRateHz())*1.5)pacingMisses++;
            }
            float elapsed=lastFrame==0L?1f/refreshRateHz():(now-lastFrame)/1_000_000_000f;
            // Idle starts at one VSYNC. During motion, integrate actual elapsed time,
            // including dropped frames; never slow simulated time to disguise a stall.
            float dt=FrameTiming.stepSeconds(elapsed,motionWasActive&&lastFrame!=0L,refreshRateHz());
            lastFrame=now;

            // Resolve ONE focused tile based on the current input state. Both the
            // retiring tile and its successor receive their targets immediately.
            // No wait, cancel/restart chain, or resetting every tile each frame.
            Tile nextTile=null, nextLabel=null;
            // A context menu owns the input, not the selected tile's focus visual.
            // Keep the underlying tile enlarged until the menu closes.
            if(!moveMode){
                if(page==0 && !focusHeader && !catalog.dock.isEmpty()){
                    nextTile=catalog.dock.get(Math.min(dockFocus,catalog.dock.size()-1));
                }else if(page==1){
                    if(focusDrawerDock && !catalog.dock.isEmpty()){
                        nextTile=catalog.dock.get(Math.min(dockFocus,catalog.dock.size()-1));
                    }else if(!catalog.grid.isEmpty()){
                        nextTile=catalog.grid.get(Math.min(gridFocus,catalog.grid.size()-1));
                        nextLabel=nextTile;
                    }
                }
            }
            if(moveMode){
                ArrayList<Tile> moving=moveDock?catalog.dock:catalog.grid;
                int picked=moveDock?dockFocus:gridFocus;
                if(!moving.isEmpty())nextTile=moving.get(Math.min(picked,moving.size()-1));
                if(!moveDock)nextLabel=nextTile;
            }
            tileFocus.select(nextTile==null?null:nextTile.scale);
            labelFocus.select(nextLabel==null?null:nextLabel.labelAlpha);
            scheduleFocusedPreparation(nextTile);
            boolean active=focusDepth.update(dt);
            startupWait+=dt;
            if(!startupStarted){
                boolean ready=wallpapers.full()!=null;
                for(Tile tile:catalog.dock)if(!tile.isEmpty()&&tile.image==null)ready=false;
                if(ready||startupWait>=1.5f){startupStarted=true;startupReveal.aim(1f);}
                active=true;
            }
            active=startupReveal.update(dt)|active;
            if(startupStarted&&!startupReveal.busy()&&returningTile==null)wallpapers.prepareOptionalTransitions();
            active=drawerFlow.update(drawer.target,dt)|active;
            active=edgeElastic.update(dt)|active;
            if(edgeX.busy()||edgeY.busy()||edgeWasMoving){
                if(edgeRegion==1||lastEdgeRegion==1)invalidateDecorations();
                if((edgeRegion==2||lastEdgeRegion==2) && headerNode!=null)headerNode.invalidate();
            }
            edgeWasMoving=edgeX.busy()||edgeY.busy();
            if(!edgeWasMoving)lastEdgeRegion=edgeRegion;
            tilePress.aim(holdingOK&&!pressStartedInMenu&&!focusHeader?1f:0f,holdingOK?MotionProfile.PRESS_IN_K:MotionProfile.PRESS_OUT_K,holdingOK?MotionProfile.PRESS_IN_D:MotionProfile.PRESS_OUT_D);
            clockPillWidth();
            String currentClock=clock();
            if(!shownClock.equals(currentClock)){
                previousClock=shownClock;shownClock=currentClock;
                clockChange.value=0;clockChange.velocity=0;clockChange.aim(1);
                clockWidth.aim(desiredClockWidth());
            }
            active=clockWidth.update(dt)|clockChange.update(dt)|active;
            listBlur.aim(drawer.target,drawer.target==0f?900f:110f,drawer.target==0f?60f:22f);boolean blurWasMoving=listBlur.busy();
            active=listBlur.update(dt)|active;if(blurWasMoving)invalidateScene();
            gridFirstRow=Math.max(0,Math.min(gridFirstRow,Math.max(0,(catalog.grid.size()+5)/6-UiGeometry.VISIBLE_ROWS)));gridScroll.aim(gridFirstRow);
            active=tilePress.update(dt)|drawer.update(dt)|gridScroll.update(dt)|press.update(dt)|headerFocusAnim.update(dt)|menuReveal.update(dt)|menuContent.update(dt)|updateMenuSelection(dt)|launchReveal.update(dt)|((returnWaiting||!resumed||!hasWindowFocus())?false:returnReveal.update(dt))|active;
            if(returningTile!=null && !returnWaiting && !returnReveal.busy()){
                Log.i(TAG,"return.motion.end source="+returningTile.id+" visible_frames="+returnDraws);returningTile=null;
            }
            // Handoff once the source tile has visibly expanded. Android owns the
            // following cross-application transition; no promise of full tvOS morph.
            if(pendingLaunch!=null && !launchDispatched && launchReveal.value>=.9995f){
                launchDispatched=true;
                Runnable action=pendingLaunch;
                pendingLaunch=null;
                post(()->{
                    if(airPlayDisplayVisible){resetLaunchMotion();return;}
                    // startActivity() can return before Android invokes onPause().
                    // Keep this flag separate from launchDispatched, which is reset
                    // by the visual handoff immediately after startActivity returns.
                    externalLaunchInProgress=true;
                    action.run();handler.postDelayed(launchSafety,1500);
                });
            }
            if(launchingTile!=null&&pendingLaunch==null&&!launchDispatched&&!launchReveal.busy())resetLaunchMotion();
            // Spatial movement stays monotone, so grid never dips below its dock row.
            if(drawer.value>1f){drawer.value=1f;drawer.velocity=0f;}
            if(drawer.value<0f){drawer.value=0f;drawer.velocity=0f;}
            for(Tile t:catalog.all){
                active=t.installSweep.update(dt)|active;
                if(t.installCompleting && t.installSessionId<0 && t.installSweep.value>=.999f){
                    t.installReveal.aim(0f);t.installCompleting=false;
                }
                active=t.installReveal.update(dt)|active;
                active=t.labelAlpha.update(dt)|active;
                active=t.scale.update(dt)|active;
                active=t.offsetX.update(dt)|active;
                active=t.offsetY.update(dt)|active;
                t.tilt.aim(moveMode?MotionProfile.reorderTilt(t.offsetX.velocity,t.offsetY.velocity,t==nextTile):0f);
                t.editLift.aim(moveMode&&t==nextTile?1f:0f);
                t.ring.aim(moveMode&&!t.isEmpty()?MotionProfile.arrangeAngle(now/1_000_000_000.0,t.id.hashCode(),t==nextTile):0f);
                active=t.tilt.update(dt)|t.editLift.update(dt)|t.ring.update(dt)|t.presence.update(dt)|active;
                if(!t.offsetX.busy()&&!t.offsetY.busy())t.traveling=false;
            }
            if(inputMenuChange.update(dt))active=true;
            else inputMenuOutgoing=null;
            if(menu==null && closingMenu!=null && !menuReveal.busy() && menuReveal.value==0f){
                closingMenu=null;
                if(dialogReveal.value>.001f||toastReveal.value>.001f)active=true;
            }
            if(dialogAction==null && !dialogReveal.busy() && dialogReveal.value==0f && dialogBackdrop!=null){
                dialogBackdrop=null;dialogBackdropArea=null;dialogBackdropKey=Long.MIN_VALUE;
            }
            for(int i=0;i<headerButtonFocus.length;i++){headerButtonFocus[i].aim(page==0&&focusHeader&&headerSelection==i&&!popupOwnsHeaderFocus()?1f:0f);active=headerButtonFocus[i].update(dt)|active;}
            headerPress.aim(focusHeader&&!popupOwnsHeaderFocus()&&holdingOK&&!pressStartedInMenu?1f:0f);active=headerPress.update(dt)|radioChange.update(dt)|active;
            Menu animatedMenu=menu!=null?menu:closingMenu;
            menuRowEmphasis.aim(animatedMenu!=null&&animatedMenu.selected>=0&&(menu==null||dialogAction==null)?1f:0f);
            active=menuRowEmphasis.update(dt)|active;
            if(animatedMenu!=null){
                active=animatedMenu.frostMix.update(dt)|active;
                boolean held=animatedMenu==menu&&holdingOK&&pressStartedInMenu&&dialogAction==null
                    &&animatedMenu.pressedRow==animatedMenu.selected;
                animatedMenu.rowPress.aim(held?1f:0f,
                    held?MotionProfile.PRESS_IN_K:MotionProfile.PRESS_OUT_K,
                    held?MotionProfile.PRESS_IN_D:MotionProfile.PRESS_OUT_D);
                active=animatedMenu.rowPress.update(dt)|active;
                // A switch may belong to any menu row, not only a radio menu.
                active=animatedMenu.switchState.update(dt)|active;
                if(animatedMenu.radioMenu()){
                    animatedMenu.separator.aim(animatedMenu.selected>1?1f:0f);
                    boolean scrolling=animatedMenu.scroll.busy();
                    active=animatedMenu.separator.update(dt)|animatedMenu.scroll.update(dt)|active;
                    if(scrolling&&!animatedMenu.scroll.busy()&&animatedMenu.sourceHeader==0)prepareWifiLabels(animatedMenu);
                    // Start the status change as the pressed row rises back up.
                    if(animatedMenu.statusMix.value>0f||animatedMenu.rowPress.value<=.45f)
                        active=animatedMenu.statusMix.update(dt)|active;
                    if(animatedMenu.sourceHeader==0){
                        active=animatedMenu.wifiHeight.update(dt)|animatedMenu.wifiListMix.update(dt)|animatedMenu.wifiBusy.update(dt)|active;
                    }
                }
            }
            if(inputMenuOutgoing!=null){
                inputMenuOutgoing.rowPress.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);
                active=inputMenuOutgoing.rowPress.update(dt)|active;
            }
            dialogChoice.aim(dialogConfirm?1f:0f);
            active=toastWidth.update(dt)|toastChange.update(dt)|toastReveal.update(dt)|dialogReveal.update(dt)|dialogChoice.update(dt)|active;
            active=advanceDialogProgress(dt)|active;
            active=moveMode||active;
            motionWasActive=active;
            if(active)postInvalidateOnAnimation();
            else if(wifiSpinnerVisible()){
                handler.removeCallbacks(wifiSpinnerTick);removeCallbacks(wifiSpinnerTick);
                postOnAnimation(wifiSpinnerTick);
            }
        }
        private final HashMap<String,TileNode> tileNodes=new HashMap<>();
        private boolean nativeTiles;
        private final Rect popupViewport=new Rect();
        private final Rect localTileClip=new Rect();
        private final class TileNode extends View {
            final MotionProfile.TileTransform pose=new MotionProfile.TileTransform();
            final Tile tile;int seenGeneration;boolean dock;int materialSlot=-2;int tint=-1;float label=-1f,progress=-1f,reveal=-1f;int session=-1;Bitmap rendered;
            private int clipTop=-1,clipBottom=-1;
            TileNode(Tile tile){super(MainActivity.this);this.tile=tile;setPivotX(138f);setPivotY(83f);setLayerType(View.LAYER_TYPE_NONE,null);}
            void updateClip(int top,int bottom){
                if(clipTop==top&&clipBottom==bottom)return;
                clipTop=top;clipBottom=bottom;
                if(top<0)setClipBounds(null);
                else{localTileClip.set(0,top,276,bottom);setClipBounds(localTileClip);}
            }
            @Override protected void onDraw(Canvas c){
                int padded=c.save();c.translate(12f,12f);
                glassMaterials.beginSurface(c);
                float z=UiGeometry.clamp(tile.scale.value,0f,1f);
                paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);
                paint.setColorFilter(focusTints[Math.round(z*64)]);
                if(tile.isEmpty())drawShortcut(c,tile,126,71,0,0,252,142);
                else if(tile.image!=null){bounds.set(-1,-1,253,143);c.drawBitmap(tile.image,null,bounds,paint);}
                else if(tile.packageName!=null){
                    material(c,0,0,252,142,UiGeometry.TILE_RADIUS,1);
                    drawFittedText(c,tile.label,126,80,25,fg(),220);
                }else drawShortcut(c,tile,126,71,0,0,252,142);
                paint.setColorFilter(null);
                drawInstallProgress(c,tile,0,0,252,142);
                if(!dock && tile.labelAlpha.value>.003f){
                    float alpha=UiGeometry.clamp(tile.labelAlpha.value,0f,1f);
                    menuBitmap(c,tileLabelBitmap(tile.label),0f,UiGeometry.LABEL_BASELINE-24f+MotionProfile.LABEL_START_Y*(1f-alpha),alpha);
                }
                c.restoreToCount(padded);
            }
        }
        private int tileGeneration;
        private final java.util.IdentityHashMap<Tile,Integer> tileSlots=new java.util.IdentityHashMap<>();
        private final ArrayList<Tile> indexedDock=new ArrayList<>(),indexedGrid=new ArrayList<>();
        private void syncTileNodes(){
            if(getWidth()==0 || getHeight()==0)return;
            canvasScale=Math.min(getWidth()/UiGeometry.WIDTH,getHeight()/UiGeometry.HEIGHT);
            canvasLeft=(getWidth()-UiGeometry.WIDTH*canvasScale)/2f;canvasTop=(getHeight()-UiGeometry.HEIGHT*canvasScale)/2f;
            int generation=++tileGeneration;
            // Rebuild positions only after install/remove/reorder, never per animation frame.
            if(!indexedDock.equals(catalog.dock)||!indexedGrid.equals(catalog.grid)){
                indexedDock.clear();indexedDock.addAll(catalog.dock);
                indexedGrid.clear();indexedGrid.addAll(catalog.grid);
                tileSlots.clear();
                for(int i=0;i<catalog.grid.size();i++)tileSlots.put(catalog.grid.get(i),i);
                for(int i=0;i<catalog.dock.size();i++)tileSlots.put(catalog.dock.get(i),-i-1);
            }
            float scrollStrain=MotionProfile.strain(gridScroll.velocity,7f,.012f);
            float dockCenter=docTop()+UiGeometry.DOCK_HEIGHT/2f;
            float clipTop=gridClipTop(),clipBottom=UiGeometry.gridClipBottom(drawer.value);
            int lastGridRow=-1;
            float gridCenter=0f;
            for(Tile tile:catalog.all){
                Integer slot=tileSlots.get(tile);
                boolean dock=slot!=null&&slot<0;
                int index=slot==null?-1:dock?-slot-1:slot;
                if(index<0 && !tile.exiting)continue;
                if(tile.exiting && tile.presence.value<.001f && !tile.presence.busy()){tile.exiting=false;continue;}
                TileNode node=tileNodes.get(tile.id);
                if(tile.exiting)dock=tile.exitDock;
                if(!tile.exiting&&!dock&&index/6!=lastGridRow){
                    lastGridRow=index/6;
                    gridCenter=UiGeometry.rowTop(lastGridRow,gridScroll.value)+UiGeometry.TILE_MAX_HEIGHT/2f+rowOffset(lastGridRow);
                }
                float y=tile.exiting?tile.exitY:(dock?dockCenter:gridCenter)+tile.offsetY.value;
                boolean morphing=tile==launchingTile||tile==returningTile;
                boolean shown=dock||tile.traveling||morphing||(y+112>=clipTop&&y-71<=clipBottom);
                if(!shown){
                    if(node!=null&&node.tile==tile){
                        node.seenGeneration=generation;node.setVisibility(View.INVISIBLE);
                    }
                    continue;
                }
                if(node==null || node.tile!=tile){
                    if(node!=null)removeSceneNode(node);
                    node=new TileNode(tile);tileNodes.put(tile.id,node);attachSceneNode(node,276,UiGeometry.TILE_NODE_HEIGHT+24);
                }
                node.seenGeneration=generation;
                boolean labelsChanged=node.dock!=dock||tile.isEmpty()&&node.materialSlot!=index;node.dock=dock;node.materialSlot=index;
                float x=tile.exiting?tile.exitX:UiGeometry.centerX(index%6)+tile.offsetX.value;
                node.setVisibility(View.VISIBLE);
                boolean selected=moveMode?(dock==moveDock && index==(dock?dockFocus:gridFocus)):
                    (dock?(page==0&&!focusHeader||page==1&&focusDrawerDock)&&index==dockFocus:page==1&&!focusDrawerDock&&index==gridFocus);
                float pushed=selected?tilePress.value:0f;
                node.pose.resolve(
                    x,y,tile.scale.value,pushed,tile.presence.value,
                    tile.retired,tile.exiting,selected,tile.traveling,
                    dock,tile==edgeTile && edgeRegion==1,
                    canvasLeft,canvasTop,canvasScale,
                    edgeX.value,edgeY.value,edgeAnchorX,edgeAnchorY,
                    tile.offsetX.velocity,tile.offsetY.velocity,scrollStrain,
                    tile.offsetX.value,tile.offsetY.value,drawer.value,
                    morphing);
                float[] tileTransform=node.pose.values;
                float sy=tileTransform[4];
                // Commit each property once; intermediate base values used to
                // dirty render nodes even when their final transform was stable.
                node.setX(tileTransform[0]);node.setY(tileTransform[1]);
                node.setScaleX(tileTransform[2]);node.setScaleY(tileTransform[3]);
                node.setRotation(tile.tilt.value+tile.ring.value);
                node.setAlpha(tileTransform[5]);
                node.setTranslationZ(tileTransform[6]);
                if(!dock && !tile.traveling && sy>.00001f){
                    int top=(int)Math.max(0,71f+(clipTop-y)/sy);
                    int bottom=(int)Math.min(UiGeometry.TILE_NODE_HEIGHT,71f+(clipBottom-y)/sy);
                    if(top==0 && bottom==UiGeometry.TILE_NODE_HEIGHT)node.updateClip(-1,-1);
                    else node.updateClip(top+12,Math.max(top,bottom)+12);
                }else node.updateClip(-1,-1);
                int tint=(int)tileTransform[7];
                if(node.tint!=tint || node.label!=tile.labelAlpha.value || node.rendered!=tile.image || node.session!=tile.installSessionId || node.progress!=tile.installSweep.value || node.reveal!=tile.installReveal.value || labelsChanged){
                    node.tint=tint;node.label=tile.labelAlpha.value;node.rendered=tile.image;node.session=tile.installSessionId;node.progress=tile.installSweep.value;node.reveal=tile.installReveal.value;node.invalidate();
                }
            }
            java.util.Iterator<java.util.Map.Entry<String,TileNode>> iterator=tileNodes.entrySet().iterator();
            while(iterator.hasNext()){
                java.util.Map.Entry<String,TileNode> entry=iterator.next();
                TileNode node=entry.getValue();
                if(node.seenGeneration!=generation||(tileNodes.size()>48&&node.getVisibility()!=View.VISIBLE)){removeSceneNode(node);iterator.remove();}
            }
            catalog.clearRetired();
            cacheStaticScene(!decorationsMoving());
            if(!nativeTiles){nativeTiles=true;invalidateScene();}
        }
        private View headerNode;
        private String headerClock="",headerStamp="";
        private int headerWifi=-1,headerSolar=-1;
        private boolean headerFocusSuppressed;
        private float headerStartup=-1f;
        private void syncHeader(){
            if(headerNode==null){
                headerNode=new View(MainActivity.this){@Override protected void onDraw(Canvas c){drawHeader(c,1f);}};
                headerNode.setPivotX(0);headerNode.setPivotY(0);attachSceneNode(headerNode,1920,150);
            }
            headerNode.setScaleX(canvasScale);headerNode.setScaleY(canvasScale);
            headerNode.setX(canvasLeft);headerNode.setY(canvasTop-150f*(1f-startupReveal.value)*canvasScale);
            headerNode.setAlpha((1-UiGeometry.clamp(drawer.value,0,1))*UiGeometry.clamp(startupReveal.value,0,1));
            boolean suppressed=popupOwnsHeaderFocus();
            boolean changed=suppressed!=headerFocusSuppressed||headerStamp.isEmpty()||!clock().equals(headerClock)||headerWifi!=controls.wifi||headerSolar!=solar.size()||headerStartup!=startupReveal.value;
            if(changed||clockWidth.busy()||clockChange.busy()||radioChange.busy()||headerButtonsBusy()||(focusHeader&&press.busy())||headerFocusAnim.busy()){
                headerFocusSuppressed=suppressed;headerClock=clock();headerWifi=controls.wifi;headerSolar=solar.size();headerStartup=startupReveal.value;headerStamp="ready";headerNode.invalidate();
            }
        }
        @Override protected void advanceFrame(long frameTimeNanos){
            startVisibleReturn();frame(frameTimeNanos);
            if(airPlayFrameReady&&!airPlayFrameVisible&&resumed&&hasWindowFocus()&&returningTile==null
                &&(!airPlayReturningFromApp||returnWindowEntered||
                    android.os.SystemClock.uptimeMillis()>=airPlayEntranceDeadline)){
                airPlayFrameVisible=true;
                handler.removeCallbacks(airPlayEntranceFallback);
                showToast("AirPlay · Nhấn Back để dừng");
                updateAirPlayTransform();
                airPlayMatte.setVisibility(View.VISIBLE);
                airPlaySurface.setTranslationX(0f);
            }
            else if(airPlayFrameVisible)updateAirPlayTransform();
            syncTileNodes();syncHeader();openRequestedApps();
        }
        @Override protected Rect overlayViewport(){
            if(airPlayFrameVisible)return toastReveal.value>.001f?overlayBounds(new RectF(390,890,1530,1080)):null;
            RectF box=null;
            Tile moving=returningTile!=null?returningTile:launchingTile;
            if(moving!=null){
                if(returningTile!=null)readTileBounds(moving,morphOrigin);
                float p=SurfaceMorph.artworkProgress(returningTile!=null?returnReveal.value:launchReveal.value);
                morphDamage.set(morphOrigin.left*(1-p),morphOrigin.top*(1-p),
                    morphOrigin.right+(1920-morphOrigin.right)*p,morphOrigin.bottom+(1080-morphOrigin.bottom)*p);
                // Bound damage to the moving surface, including the prepared tile's
                // transparent gutter and antialiasing. View.layout damages both old
                // and new bounds, so the old image is erased during shrink/rebound.
                morphDamage.inset(-6f,-6f);box=morphDamage;
            }

            if(dialogReveal.value>.001f){
                RectF panel=dialogRect();panel.inset(-48f,-72f);
                if(box==null)box=panel;else box.union(panel);
            }
            Menu m=menu!=null?menu:closingMenu;
            if(m!=null){RectF menuBox=menuVisualRect(m);menuBox.inset(-32,-32);if(box==null)box=menuBox;else box.union(menuBox);}
            if(toastReveal.value>.001f){if(box==null)box=new RectF(390,890,1530,1080);else box.union(390,890,1530,1080);}
            return box==null?null:overlayBounds(box);
        }
        private Rect overlayBounds(RectF box){
            popupViewport.set(Math.max(0,(int)(canvasLeft+box.left*canvasScale)),
                Math.max(0,(int)(canvasTop+box.top*canvasScale)),
                Math.min(getWidth(),(int)Math.ceil(canvasLeft+box.right*canvasScale)),
                Math.min(getHeight(),(int)Math.ceil(canvasTop+box.bottom*canvasScale)));
            return popupViewport;
        }
        @Override protected boolean sceneMoving(){
            return listBlur.busy();
        }
        @Override protected boolean decorationsMoving(){
            return drawer.busy()||listBlur.busy()||!startupStarted||startupReveal.busy()||dockSpring.busy()||(edgeRegion==1&&(edgeDeformed()||edgeWasMoving));
        }
        private final Rect decorationViewport=new Rect();
        @Override protected Rect decorationsViewport(){
            if(!nativeTiles){decorationViewport.set(0,0,getWidth(),getHeight());return decorationViewport;}
            float top=docTop();
            decorationViewport.set(Math.max(0,(int)Math.floor(canvasLeft+(UiGeometry.DOCK_LEFT-80f)*canvasScale)),
                Math.max(0,(int)Math.floor(canvasTop+(top-80f)*canvasScale)),
                Math.min(getWidth(),(int)Math.ceil(canvasLeft+(UiGeometry.DOCK_LEFT+UiGeometry.DOCK_WIDTH+80f)*canvasScale)),
                Math.min(getHeight(),(int)Math.ceil(canvasTop+(top+UiGeometry.DOCK_HEIGHT+80f)*canvasScale)));
            return decorationViewport;
        }
        @Override protected void drawDecorations(Canvas c){
            decorationDrawnDrawer=drawer.value;decorationDrawnTop=docTop();
            int saved=c.save();c.translate(canvasLeft,canvasTop);c.scale(canvasScale,canvasScale);
            try{drawHomeAndDrawer(c);}catch(RuntimeException error){renderFailure=error;Log.e(TAG,"render.failed.decorations",error);}
            finally{c.restoreToCount(saved);}
        }
        @Override protected void drawOverlay(Canvas c){
            int saved=c.save();c.translate(canvasLeft,canvasTop);c.scale(canvasScale,canvasScale);
            glassMaterials.beginSurface(c);
            try{
                if(airPlayFrameVisible){
                    drawToast(c);return;
                }
                if(menu!=null||closingMenu!=null)drawMenu(c);
                drawToast(c);drawDialog(c);
                if(launchingTile!=null && launchReveal.value>.005f)drawLaunchMorph(c);
                if(returningTile!=null)drawReturnMorph(c);
            }catch(RuntimeException error){renderFailure=error;Log.e(TAG,"render.failed.popup",error);}
            finally{textOpacity=1f;c.restoreToCount(saved);}
        }
        private long sceneDrawCount;
        private float decorationDrawnDrawer,decorationDrawnTop;
        private float sceneDrawnDrawer,sceneDrawnBlur;
        @Override protected void drawScene(Canvas real){
            sceneDrawCount++;sceneDrawnDrawer=drawer.value;sceneDrawnBlur=listBlur.value;
            if(renderFailure!=null){drawRenderFailure(real,renderFailure);return;}
            try{
                canvasScale=Math.min(real.getWidth()/UiGeometry.WIDTH,real.getHeight()/UiGeometry.HEIGHT);
                canvasLeft=(real.getWidth()-UiGeometry.WIDTH*canvasScale)/2f;
                canvasTop=(real.getHeight()-UiGeometry.HEIGHT*canvasScale)/2f;
                int saved=real.save();real.translate(canvasLeft,canvasTop);real.scale(canvasScale,canvasScale);
                wallpaper(real);
                real.restoreToCount(saved);
                // Targets may change during drawing, so never miss the first VSYNC after focus changes.
                if(tilePress.busy()||drawer.busy()||gridScroll.busy()||press.busy()||headerFocusAnim.busy()||menuReveal.busy()||menuContent.busy()||menuSelection.busy()||launchReveal.busy()||returnReveal.busy())
                    postInvalidateOnAnimation();
            }catch(RuntimeException | LinkageError | AssertionError drawError){
                renderFailure=drawError;
                Log.e(TAG,"render.failed",drawError);
                drawRenderFailure(real,drawError);
            }
        }
        private void drawRenderFailure(Canvas c,Throwable error){
            c.drawColor(0xff101014);
            Paint fallback=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
            fallback.setTypeface(regular!=null?regular:Typeface.DEFAULT);
            fallback.setColor(Color.WHITE);fallback.setTextAlign(Paint.Align.CENTER);fallback.setTextSize(24f);
            c.drawText("pdmvOS gặp lỗi khi dựng giao diện",c.getWidth()/2f,c.getHeight()/2f-20f,fallback);
            fallback.setColor(Color.WHITE);fallback.setTextSize(16f);
            String name=error==null?"Unknown":error.getClass().getSimpleName();
            c.drawText(name+" · chạy tools/diagnose-start.sh",c.getWidth()/2f,c.getHeight()/2f+20f,fallback);
        }
        private void drawHomeAndDrawer(Canvas c){
            glassMaterials.beginSurface(c);
            float progress=UiGeometry.clamp(drawer.value,0f,1f);
            glassMaterials.setSceneBlur(UiGeometry.clamp(listBlur.value,0,1));
            drawGrid(c,progress);
            drawDock(c,docTop(),progress);

        }
        private final SpringValue toastWidth=new SpringValue(0f,340f,29f),toastChange=new SpringValue(1f,440f,38f);
        private String previousToast="";
        private final SpringValue toastReveal=new SpringValue(0f,MotionProfile.TOAST_OPEN_K,MotionProfile.TOAST_OPEN_D);
        private final SpringValue dialogChoice=new SpringValue(0f,420f,30f);
        private final SpringValue dialogReveal=new SpringValue(0f,MotionProfile.DIALOG_OPEN_K,MotionProfile.DIALOG_OPEN_D);
        
        private final SpringValue radioChange=new SpringValue(1f,380f,36f);
        private int previousWifi=controls.wifi;
        private final WifiFeedback wifiFeedback=new WifiFeedback(controls.wifi);
        private String announcedWifiName=controls.connectedWifiName;
        private final SpringValue[] headerButtonFocus={new SpringValue(0,440,34),new SpringValue(0,440,34),new SpringValue(0,440,34),new SpringValue(0,440,34)};
        private final SpringValue headerPress=new SpringValue(0,440,34);
        private boolean headerButtonsBusy(){if(headerPress.busy())return true;for(SpringValue v:headerButtonFocus)if(v.busy())return true;return false;}
        private String toastMessage="",dialogTitle="",dialogBody="",dialogButton="";
        private Runnable dialogAction;
        private boolean dialogConfirm,updateDialog,destructiveDialog;
        private int dialogPressedIndex=-1;
        private int dialogDismissals;
        private static final float POPUP_TITLE_SIZE=25f,POPUP_TEXT_SIZE=23f;
        private static final float DIALOG_WIDTH=480f,DIALOG_LINE_HEIGHT=31f;
        private static final float DIALOG_BODY_TOP=84f,DIALOG_PROGRESS_HEIGHT=36f;
        private int dialogProgress=-1;
        private float shownDialogProgress;
        private final Runnable finishUpdateProgress=()->{
            if(updateDialog&&updater.state()==LauncherUpdate.State.READY)renderUpdateDialog();
        };
        private boolean advanceDialogProgress(float dt){
            if(dialogProgress<0||shownDialogProgress>=dialogProgress)return false;
            shownDialogProgress=MotionProfile.stepExponential(shownDialogProgress,dialogProgress,dt,.16f,.2f);
            if(shownDialogProgress<dialogProgress)return true;
            if(dialogProgress==100&&updateDialog)handler.postDelayed(finishUpdateProgress,140);
            return true;
        }
        private final Runnable hideToast=()->{toastReveal.aim(0f,MotionProfile.TOAST_CLOSE_K,MotionProfile.TOAST_CLOSE_D);invalidate();};
        private boolean controlsRefreshing;
        private int controlRequest;
        private void requestControlRefresh(){
            if(controlsRefreshing||isDestroyed())return;
            controlsRefreshing=true;int request=++controlRequest;
            maintenanceWorker.execute(()->{
                TvControls.Snapshot snapshot=controls.readState();
                handler.post(()->{
                    controlsRefreshing=false;
                    if(isDestroyed()||!resumed||request!=controlRequest)return;
                    presentControlStates(snapshot);
                });
            });
        }
        private void refreshControlStates(){
            // Explicit user actions supersede any periodic snapshot in flight.
            ++controlRequest;
            presentControlStates(controls.readState());
        }
        private void presentControlStates(TvControls.Snapshot snapshot){
            int oldWifi=controls.wifi,oldConnected=controls.connectedWifiId,oldConnecting=controls.connectingWifiId;
            controls.applyState(snapshot);
            presentWifiState(controls.wifi);
            if(controls.wifiToggleFailed){
                controls.wifiToggleFailed=false;
                showToast("Wi-Fi chưa đổi trạng thái · Thử lại trong Cài đặt");
            }
            if(controls.wifiConnectFailed&&dialogAction==null){
                controls.wifiConnectFailed=false;
                if(wifiMenuOpen()&&resumed&&hasWindowFocus()){
                    openSystemWifi("Không kết nối được Wi-Fi · Kiểm tra mật khẩu trong Cài đặt");
                    return;
                }
            }
            if(menu!=null&&menu.sourceHeader==0){
                menu.wifiBusy.aim(controls.wifiTogglePending?1f:0f);
                updateRadioMenu(menu,controls.wifi!=0);
                if(oldConnected!=controls.connectedWifiId||oldConnecting!=controls.connectingWifiId)
                    updateWifiIndicators(menu);
                if(oldWifi!=controls.wifi||oldConnected!=controls.connectedWifiId)wifiScanDirty=true;
                if(oldWifi==0&&controls.wifi!=0)requestWifiScan(true);
                if(android.os.SystemClock.elapsedRealtime()-lastWifiScan>=15000)requestWifiScan(false);
                if(wifiScanDirty&&!holdingOK&&dialogAction==null&&menu.rowPress.value<.1f)refreshWifiRows(menu);
            }
            
            if(oldWifi!=controls.wifi){
                previousWifi=oldWifi;radioChange.value=0;radioChange.velocity=0;radioChange.aim(1);
                
                invalidateScene();invalidate();
            }
        }
        private void presentWifiState(int current){
            int event=wifiFeedback.observe(current,resumed&&hasWindowFocus(),android.os.SystemClock.elapsedRealtime());
            String name=controls.connectedWifiName;
            boolean changed=current==2&&!name.isEmpty()&&!name.equals(announcedWifiName)&&resumed&&hasWindowFocus();
            if(event==WifiFeedback.CONNECTED||changed){
                announcedWifiName=name;
                showToast(name.isEmpty()?"Đã kết nối Wi-Fi":"Đã kết nối "+name);
            }else if(event!=WifiFeedback.NONE)showToast("Wi-Fi · "+WifiFeedback.label(event));
        }
        private final Runnable statusTick=new Runnable(){
            @Override public void run(){
                if(!resumed)return;
                if(launchingTile!=null||returningTile!=null||drawer.busy()||gridScroll.busy()||tilePress.busy()||menuReveal.busy()||tileFocus.selected()!=null&&tileFocus.selected().busy()){
                    handler.postDelayed(this,250);return;
                }
                requestControlRefresh();if(installTracker!=null)installTracker.poll();
                if(hasWindowFocus()&&menu==null&&dialogAction==null&&updater!=null){
                    updater.checkIfDue();
                    if(updater.shouldAnnounce())showToast("Có pdmvOS "+updater.version()+" · Nhấn Cài đặt");
                }
                handler.postDelayed(this,controls.wifiTogglePending?150:wifiMenuOpen()||controls.connectingWifiId>=0?500:2000);
            }
        };
        private RectF glassCaptureArea(RectF bounds){
            // Three box passes at radius 3 and 1/8 scale need 72 screen pixels
            // of context; keep 80 so cropped edges never clamp into visible glass.
            RectF area=new RectF(bounds);area.inset(-80f,-80f);
            area.intersect(0,0,UiGeometry.WIDTH,UiGeometry.HEIGHT);return area;
        }
        private Bitmap captureGlassRegion(RectF area,int radius,int overlays){
            Bitmap sample=sampleGlassRegion(area,radius,overlays);
            float divisor=radius==6?8f:4f;
            try{return WallpaperStore.blur(sample,Math.max(1,Math.round(radius*4f/divisor)));}
            finally{sample.recycle();}
        }
        private Bitmap sampleGlassRegion(RectF area,int radius,int overlays){
            // Popup glass is deliberately low-frequency: sample at 1/8 scale
            // with the same screen-space blur, instead of blurring four times
            // as many pixels for detail that the material immediately removes.
            float divisor=radius==6?8f:4f;
            int width=Math.max(1,(int)Math.ceil(area.width()/divisor)),height=Math.max(1,(int)Math.ceil(area.height()/divisor));
            Bitmap sample=Bitmap.createBitmap(width,height,Bitmap.Config.ARGB_8888);
            paintGlassRegion(new Canvas(sample),area,width,height,overlays);return sample;
        }
        private Picture recordGlassRegion(RectF area,int radius,int overlays){
            float divisor=radius==6?8f:4f;
            int width=Math.max(1,(int)Math.ceil(area.width()/divisor)),height=Math.max(1,(int)Math.ceil(area.height()/divisor));
            Picture picture=new Picture();Canvas recording=picture.beginRecording(width,height);
            try{paintGlassRegion(recording,area,width,height,overlays);}finally{picture.endRecording();}
            return picture;
        }
        private void paintGlassRegion(Canvas scene,RectF area,int width,int height,int overlays){
            scene.scale(width/area.width(),height/area.height());scene.translate(-area.left,-area.top);
            boolean previous=nativeTiles;
            glassMaterials.beginCapture();
            try{
                nativeTiles=true;wallpaper(scene);drawHomeAndDrawer(scene);
                int saved=scene.save();scene.scale(1f/canvasScale,1f/canvasScale);scene.translate(-canvasLeft,-canvasTop);
                drawBackdropNodes(scene);scene.restoreToCount(saved);
                if(overlays>=1 && (menu!=null||closingMenu!=null)){glassMaterials.beginSurface(scene);drawMenu(scene);}
                if(overlays>=2){glassMaterials.beginSurface(scene);drawToast(scene);}
            }finally{glassMaterials.endCapture();nativeTiles=previous;}
        }
        private void showToast(String message){
            // Resolve the first backdrop in drawToast without delaying the message.
            // Subsequent motion updates use one bounded pixel-blur job.
            invalidateToastBackdrop();
            if(!toastMessage.equals(message)){previousToast=toastMessage;toastMessage=message;toastChange.value=0;toastChange.velocity=0;toastChange.aim(1f);}
            configureTextPaint(measurePaint,24,false);float desired=Math.min(1100,measurePaint.measureText(normalizedText(message))+88);
            if(toastReveal.value<.001f){toastWidth.value=desired;toastWidth.velocity=0;}
            toastWidth.aim(desired);toastReveal.aim(1f,MotionProfile.TOAST_OPEN_K,MotionProfile.TOAST_OPEN_D);handler.removeCallbacks(hideToast);handler.postDelayed(hideToast,3200);invalidate();
        }
        private long toastSceneKey=Long.MIN_VALUE;
        private long underlyingSceneKey(){
            return underlyingSceneKey(null);
        }
        private final RectF sceneKeyBounds=new RectF();
        private long mixSceneValue(long key,float value){return key*31+Float.floatToIntBits(value);}
        private long underlyingSceneKey(RectF area){
            long key=System.identityHashCode(wallpapers.full());
            key=key*31+System.identityHashCode(wallpapers.frost(2));
            key=mixSceneValue(key,drawer.value);key=mixSceneValue(key,listBlur.value);key=mixSceneValue(key,gridScroll.value);
            if(edgeRegion==1||(edgeRegion==2&&(area==null||area.top<150))){
                key=mixSceneValue(key,edgeX.value);key=mixSceneValue(key,edgeY.value);
            }
            key=mixSceneValue(key,startupReveal.value);key=mixSceneValue(key,dockSpring.value);
            if(headerNode!=null&&(area==null||area.top<150)){
                key=key*31+headerStamp.hashCode();
                key=mixSceneValue(key,clockWidth.value);key=mixSceneValue(key,clockChange.value);
                key=mixSceneValue(key,radioChange.value);key=mixSceneValue(key,headerPress.value);
                key=mixSceneValue(key,headerFocusAnim.value);
                for(SpringValue focus:headerButtonFocus)key=mixSceneValue(key,focus.value);
            }
            for(Tile tile:catalog.all){
                TileNode node=tileNodes.get(tile.id);
                if(area!=null && !moveMode){
                    if(node==null||node.getVisibility()!=VISIBLE)continue;
                    // Exclude only the transparent antialiasing gutter. Its
                    // transform cannot change any pixel behind the popup.
                    RectF bounds=sceneKeyBounds;bounds.set(11,11,node.getWidth()-11,node.getHeight()-11);
                    node.getMatrix().mapRect(bounds);bounds.offset(node.getLeft()-canvasLeft,node.getTop()-canvasTop);
                    bounds.set(bounds.left/canvasScale,bounds.top/canvasScale,bounds.right/canvasScale,bounds.bottom/canvasScale);
                    if(!RectF.intersects(area,bounds))continue;
                }
                key=key*31+System.identityHashCode(tile);
                key=key*31+System.identityHashCode(tile.image);
                key=key*31+tile.installSessionId;key=key*31+Float.floatToIntBits(tile.installSweep.value);key=key*31+Float.floatToIntBits(tile.installReveal.value);
                key=mixSceneValue(key,tile.scale.value);key=mixSceneValue(key,tile.offsetX.value);key=mixSceneValue(key,tile.offsetY.value);
                key=mixSceneValue(key,tile.labelAlpha.value);key=mixSceneValue(key,tile.presence.value);key=mixSceneValue(key,tile.tilt.value);key=mixSceneValue(key,tile.ring.value);
                key=key*31+Float.floatToIntBits(tilePress.value);
                if(node!=null){
                    key=mixSceneValue(key,node.getX());key=mixSceneValue(key,node.getY());key=mixSceneValue(key,node.getScaleX());
                    key=mixSceneValue(key,node.getScaleY());key=mixSceneValue(key,node.getRotation());key=mixSceneValue(key,node.getAlpha());
                    key=key*31+node.getVisibility();
                }
            }
            return key;
        }
        private final RectF toastCaptureArea=new RectF();
        private RectF toastCaptureBounds(){
            float half=Math.max(88f,Math.max(toastWidth.value,toastWidth.target))/2f;
            // Three radius-12 box passes at quarter scale reach 144 world pixels.
            // Keep 160 pixels of context and the original 4-pixel sample grid.
            float left=Math.max(0f,(float)Math.floor((960f-half-160f)/16f)*16f);
            float right=Math.min(1920f,(float)Math.ceil((960f+half+160f)/16f)*16f);
            toastCaptureArea.set(left,864f,right,1080f);return toastCaptureArea;
        }
        private long toastSceneKey(){
            RectF area=toastCaptureBounds();long key=sceneWithMenuKey(area);
            return mixSceneValue(mixSceneValue(key,area.left),area.right);
        }
        private long sceneWithMenuKey(RectF area){
            long key=underlyingSceneKey(area);
            Menu behind=menu!=null?menu:closingMenu;
            if(behind!=null){
                RectF bounds=menuVisualRect(behind);bounds.inset(-28,-52);
                if(RectF.intersects(bounds,area)){
                    key=key*31+System.identityHashCode(behind);
                    key=mixSceneValue(key,menuReveal.value);key=mixSceneValue(key,menuContent.value);
                    key=mixSceneValue(key,menuSelection.value);key=mixSceneValue(key,menuRowEmphasis.value);
                    key=mixSceneValue(key,press.value);key=mixSceneValue(key,behind.frostMix.value);
                    if(edgeRegion==3){key=mixSceneValue(key,edgeX.value);key=mixSceneValue(key,edgeY.value);}
                }
            }
            return key;
        }
        private void releaseCapturePicture(Picture picture){
            // Raster replay has completed on this worker. Drop recorded bitmap,
            // shader and path references now instead of waiting for Picture GC.
            // This Picture is private to one capture and is never published.
            try{picture.beginRecording(1,1);picture.endRecording();}
            catch(RuntimeException|OutOfMemoryError error){Log.w(TAG,"Capture record cleanup deferred",error);}
        }
        private java.util.concurrent.ExecutorService toastWorker;
        private boolean toastWorkPending;
        private volatile boolean toastWorkerClosed;
        private boolean menuWorkPending;
        private java.util.concurrent.ExecutorService materialWorker(){
            if(toastWorker==null)toastWorker=new java.util.concurrent.ThreadPoolExecutor(
                0,1,15,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.LinkedBlockingQueue<>(),
                task->new Thread(()->{android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);task.run();},"pdmvOS-material"));
            return toastWorker;
        }
        private int toastBackdropEpoch;
        private static final int TOAST_BLUR_RADIUS=5;
        private void invalidateToastBackdrop(){++toastBackdropEpoch;toastSceneKey=Long.MIN_VALUE;}
        private void refreshToastBackdrop(){
            if(airPlayFrameVisible){refreshAirPlayToastBackdrop();return;}
            long key=toastSceneKey();if(key==toastSceneKey||toastWorkerClosed)return;
            RectF area=new RectF(toastCaptureBounds());
            // A new message has a correct backdrop in its first visible frame.
            if(toastSceneKey==Long.MIN_VALUE){
                Bitmap blurred=captureGlassRegion(area,TOAST_BLUR_RADIUS,1);
                glassMaterials.setToastBackdrop(blurred,area);toastSceneKey=key;return;
            }
            // Record View/Drawable commands on UI. Replay the completed immutable
            // picture and blur pixels off-thread; never queue old animation frames.
            if(toastWorkPending)return;
            materialWorker();
            Picture picture=recordGlassRegion(area,TOAST_BLUR_RADIUS,1);int epoch=toastBackdropEpoch;toastWorkPending=true;
            toastWorker.execute(()->{
                Bitmap result=null,sample=null;
                try{
                    sample=Bitmap.createBitmap(picture.getWidth(),picture.getHeight(),Bitmap.Config.ARGB_8888);
                    new Canvas(sample).drawPicture(picture);result=WallpaperStore.blur(sample,TOAST_BLUR_RADIUS);result.prepareToDraw();
                }catch(RuntimeException|OutOfMemoryError error){Log.w(TAG,"Toast blur unavailable",error);}
                finally{if(sample!=null)sample.recycle();releaseCapturePicture(picture);}
                Bitmap ready=result;
                if(toastWorkerClosed){if(ready!=null)ready.recycle();return;}
                handler.post(()->{
                    toastWorkPending=false;
                    if(toastWorkerClosed||epoch!=toastBackdropEpoch){if(ready!=null)ready.recycle();return;}
                    if(ready!=null){glassMaterials.setToastBackdrop(ready,area);toastSceneKey=key;invalidate();}
                });
            });
        }
        private Bitmap airPlayToastFrame,airPlayToastBackground;
        private final Paint airPlayToastUnderlay=new Paint(3);
        private final Matrix airPlayToastMatrix=new Matrix();
        private final RectF airPlayToastArea=new RectF();
        private void setAirPlayToastBackdrop(Bitmap bitmap,RectF area){
            airPlayToastBackground=bitmap;airPlayToastArea.set(area);
            airPlayToastUnderlay.setShader(new android.graphics.BitmapShader(bitmap,android.graphics.Shader.TileMode.CLAMP,android.graphics.Shader.TileMode.CLAMP));
            glassMaterials.setToastBackdrop(bitmap,area);
        }
        private boolean airPlayToastCopyPending;
        private long airPlayToastNextCopy;
        private int airPlayToastSamples,airPlayToastSourceSession,airPlayToastGeneration;
        private final Runnable airPlayToastRefresh=()->{if(airPlayFrameVisible&&toastReveal.value>.001f)invalidate();};
        private Bitmap airPlayToastPixels(Bitmap frame,RectF area){
            Bitmap sample=Bitmap.createBitmap(Math.max(1,(int)Math.ceil(area.width()/4f)),Math.max(1,(int)Math.ceil(area.height()/4f)),Bitmap.Config.ARGB_8888);
            Canvas canvas=new Canvas(sample);canvas.drawColor(Color.BLACK);
            canvas.scale(sample.getWidth()/area.width(),sample.getHeight()/area.height());canvas.translate(-area.left,-area.top);
            if(frame!=null){
                float fit=Math.min(UiGeometry.WIDTH/frame.getWidth(),UiGeometry.HEIGHT/frame.getHeight());
                float width=frame.getWidth()*fit,height=frame.getHeight()*fit;
                canvas.drawBitmap(frame,null,new RectF((UiGeometry.WIDTH-width)/2,(UiGeometry.HEIGHT-height)/2,(UiGeometry.WIDTH+width)/2,(UiGeometry.HEIGHT+height)/2),new Paint(3));
            }
            try{return WallpaperStore.blur(sample,TOAST_BLUR_RADIUS);}finally{sample.recycle();}
        }
        private void refreshAirPlayToastBackdrop(){
            RectF area=new RectF(toastCaptureBounds());
            if(toastSceneKey==Long.MIN_VALUE){
                // Never let a previous launcher texture show through while PixelCopy is pending.
                setAirPlayToastBackdrop(airPlayToastPixels(airPlayToastFrame,area),area);toastSceneKey=0;
            }
            if(android.os.SystemClock.uptimeMillis()<airPlayToastNextCopy||airPlayToastCopyPending||toastWorkerClosed||airPlaySurface==null||!airPlaySurface.videoSurface.getHolder().getSurface().isValid())return;
            airPlayToastCopyPending=true;airPlayToastNextCopy=android.os.SystemClock.uptimeMillis()+120;
            int session=airPlaySession,epoch=toastBackdropEpoch,generation=airPlayToastGeneration;
            float scale=480f/Math.max(airPlayWidth,airPlayHeight);
            Bitmap frame=Bitmap.createBitmap(Math.max(1,Math.round(airPlayWidth*scale)),Math.max(1,Math.round(airPlayHeight*scale)),Bitmap.Config.ARGB_8888);
            try{
                android.view.PixelCopy.request(airPlaySurface.videoSurface,frame,result->{
                    if(result!=android.view.PixelCopy.SUCCESS||!airPlayFrameVisible||session!=airPlaySession||generation!=airPlayToastGeneration||toastWorkerClosed){
                        frame.recycle();airPlayToastCopyPending=false;
                        handler.removeCallbacks(airPlayToastRefresh);handler.postDelayed(airPlayToastRefresh,120);return;
                    }
                    materialWorker().execute(()->{
                        Bitmap blurred=null;
                        try{blurred=airPlayToastPixels(frame,area);blurred.prepareToDraw();}
                        catch(RuntimeException|OutOfMemoryError failure){Log.w(TAG,"AirPlay toast blur unavailable",failure);}
                        Bitmap ready=blurred;
                        handler.post(()->{
                            airPlayToastCopyPending=false;
                            if(!airPlayFrameVisible||session!=airPlaySession||generation!=airPlayToastGeneration||toastWorkerClosed){frame.recycle();if(ready!=null)ready.recycle();return;}
                            if(airPlayToastFrame!=null)airPlayToastFrame.recycle();airPlayToastFrame=frame;
                            if(ready!=null&&epoch==toastBackdropEpoch){
                                setAirPlayToastBackdrop(ready,area);toastSceneKey=0;airPlayToastSourceSession=session;airPlayToastSamples++;invalidate();
                            }else if(ready!=null)ready.recycle();
                            handler.removeCallbacks(airPlayToastRefresh);handler.postDelayed(airPlayToastRefresh,120);
                        });
                    });
                },handler);
            }catch(RuntimeException failure){frame.recycle();airPlayToastCopyPending=false;}
        }
        private void drawToast(Canvas c){
            if(toastReveal.value<.001f)return;
            refreshToastBackdrop();
            // Offscreen node capture changes the material's sampling frame.
            // Rebind it to this canvas before the toast slide transform is applied.
            glassMaterials.beginSurface(c);
            int save=c.save();
            c.translate(0,(UiGeometry.HEIGHT-TOAST_TOP)*(1-toastReveal.value));
            configureTextPaint(measurePaint,24,false);
            Paint.FontMetrics metrics=measurePaint.getFontMetrics();
            float h=Math.max(28,metrics.descent-metrics.ascent)+32;
            float w=Math.max(88,toastWidth.value);
            if(airPlayFrameVisible&&airPlayToastBackground!=null){
                // Supply the real scene beneath the translucent coating as well:
                // otherwise its remaining transparency still exposes the launcher.
                float scale=airPlayToastArea.width()/airPlayToastBackground.getWidth();
                airPlayToastMatrix.setScale(scale,scale);
                airPlayToastMatrix.postTranslate(airPlayToastArea.left,airPlayToastArea.top-(UiGeometry.HEIGHT-TOAST_TOP)*(1-toastReveal.value));
                airPlayToastUnderlay.getShader().setLocalMatrix(airPlayToastMatrix);
                c.drawRoundRect(960-w/2,TOAST_TOP,960+w/2,TOAST_TOP+h,h/2,h/2,airPlayToastUnderlay);
            }
            material(c,960-w/2,TOAST_TOP,w,h,h/2,4);
            drawSolar(c,"info",960-w/2+38,TOAST_TOP+h/2,28,accent());
            float content=UiGeometry.clamp(toastChange.value,0,1);
            float baseline=h/2-(metrics.ascent+metrics.descent)/2;
            int textWidth=Math.max(1,Math.round(w-88)),textHeight=Math.max(1,Math.round(h));
            if(!previousToast.isEmpty()&&1-content>.001f)
                menuBitmap(c,toastLabelBitmap(previousToast,textWidth,textHeight,baseline),960-w/2+64,TOAST_TOP,1-content);
            if(!toastMessage.isEmpty()&&content>.001f)
                menuBitmap(c,toastLabelBitmap(toastMessage,textWidth,textHeight,baseline),960-w/2+64,TOAST_TOP,content);
            textOpacity=1f;
            c.restoreToCount(save);
        }
        private void showDialog(String title,String body,String button,Runnable action){
            clearEdgeOnContextSwitch();
            closeMenu();
            holdingOK=false;pressStartedInDialog=false;handler.removeCallbacks(holdAction);settleReturnState(press,0f);
            dialogTitle=title;dialogBody=body;dialogButton=button;dialogAction=action;dialogConfirm=false;dialogPressedIndex=-1;
            settleReturnState(dialogChoice,0);
            handler.removeCallbacks(finishUpdateProgress);
            updateDialog=false;destructiveDialog=false;dialogProgress=-1;shownDialogProgress=0f;
            dialogBackdropEpoch++;dialogBackdropFine=false;dialogBackdropKey=Long.MIN_VALUE;dialogReveal.aim(1f,MotionProfile.DIALOG_OPEN_K,MotionProfile.DIALOG_OPEN_D);invalidate();
        }
        private Bitmap dialogBackdrop;
        private RectF dialogBackdropArea;
        private long dialogBackdropKey=Long.MIN_VALUE;
        private boolean dialogBackdropFine,dialogBackdropPending;
        private int dialogBackdropEpoch;
        private void refreshDialogBackdrop(RectF panel){
            RectF area=glassCaptureArea(panel);long key=sceneWithMenuKey(area);
            if(dialogBackdrop==null||dialogBackdropKey==Long.MIN_VALUE||!area.equals(dialogBackdropArea)){
                dialogBackdrop=captureGlassRegion(area,6,1);dialogBackdropArea=area;dialogBackdropKey=key;dialogBackdropFine=false;
            }
            if(!dialogBackdropPending&&(!dialogBackdropFine||key!=dialogBackdropKey)&&!toastWorkerClosed){
                Picture picture=recordGlassRegion(area,6,1);int epoch=dialogBackdropEpoch;dialogBackdropPending=true;
                materialWorker().execute(()->{
                    Bitmap sample=null,result=null;
                    try{
                        sample=Bitmap.createBitmap(picture.getWidth(),picture.getHeight(),Bitmap.Config.ARGB_8888);
                        new Canvas(sample).drawPicture(picture);result=WallpaperStore.popupBlur(sample,3);result.prepareToDraw();
                    }catch(RuntimeException|OutOfMemoryError error){Log.w(TAG,"Dialog backdrop unavailable",error);}
                    finally{if(sample!=null)sample.recycle();releaseCapturePicture(picture);}
                    Bitmap ready=result;
                    if(toastWorkerClosed){if(ready!=null)ready.recycle();return;}
                    handler.post(()->{
                        dialogBackdropPending=false;
                        if(toastWorkerClosed||epoch!=dialogBackdropEpoch||dialogReveal.value<.001f){if(ready!=null)ready.recycle();invalidate();return;}
                        if(ready!=null){dialogBackdrop=ready;dialogBackdropArea=area;dialogBackdropKey=key;dialogBackdropFine=true;invalidateOverlay();}
                    });
                });
            }
            glassMaterials.setMenuBackdrop(dialogBackdrop,dialogBackdropArea);
        }
        private void dismissDialog(){
            clearEdgeOnContextSwitch();
            dialogDismissals++;
            handler.removeCallbacks(finishUpdateProgress);
            dialogAction=null;updateDialog=false;dialogReveal.aim(0f,MotionProfile.DIALOG_CLOSE_K,MotionProfile.DIALOG_CLOSE_D);holdingOK=false;pressStartedInDialog=false;press.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);invalidate();
        }
        private String measuredDialogBody;
        private ArrayList<String> measuredDialogLines;
        private ArrayList<String> dialogLines(){
            if(dialogBody.equals(measuredDialogBody)&&measuredDialogLines!=null)return measuredDialogLines;
            configureTextPaint(measurePaint,POPUP_TEXT_SIZE,false);ArrayList<String> lines=new ArrayList<>();String line="";
            for(String word:normalizedText(dialogBody).split(" ")){String next=line.isEmpty()?word:line+" "+word;
                if(measurePaint.measureText(next)>DIALOG_WIDTH-2*UiGeometry.POPUP_TITLE_INSET&&!line.isEmpty()){lines.add(line);line=word;}else line=next;}
            lines.add(line);measuredDialogBody=dialogBody;measuredDialogLines=lines;return lines;
        }
        private RectF dialogRect(){
            UiGeometry.dialogRect(dialogLines().size(),dialogProgress>=0,rectScratch);
            return new RectF(rectScratch[0],rectScratch[1],rectScratch[2],rectScratch[3]);
        }
        private RectF dialogButtonRect(RectF panel,int index){
            UiGeometry.dialogButtonRect(panel.left,panel.right,panel.bottom,!dialogButton.isEmpty(),index,rectScratch);
            return new RectF(rectScratch[0],rectScratch[1],rectScratch[2],rectScratch[3]);
        }
        private final SurfaceMotion.Frame dialogPose=new SurfaceMotion.Frame(),floatingMenuPose=new SurfaceMotion.Frame();
        private void drawDialog(Canvas c){
            float q=UiGeometry.clamp(dialogReveal.value,0,1);if(q<.001f)return;
            RectF r=dialogRect();
            refreshDialogBackdrop(r);glassMaterials.beginSurface(c);
            int save=q==1f?c.save():c.saveLayerAlpha(r.left-28,r.top-28,r.right+28,r.bottom+28,(int)(255*q),Canvas.ALL_SAVE_FLAG);
            glassMaterials.setLiveRims(edgeRegion==4 && edgeDeformed());
            if(edgeRegion==4)stretchEdge(c,r,.009f);
            SurfaceMotion.resolve(SurfaceMotion.DIALOG,dialogReveal.value,dialogReveal.velocity,dialogPose);
            c.translate(0,dialogPose.y);c.scale(dialogPose.scaleX,dialogPose.scaleY,r.centerX(),r.centerY());
            material(c,r.left,r.top,r.width(),r.height(),UiGeometry.POPUP_RADIUS,3);
            glassMaterials.setLiveRims(false);
            float left=r.left+UiGeometry.POPUP_PADDING,right=r.right-UiGeometry.POPUP_PADDING;
            menuBitmap(c,dialogContentBitmap(Math.round(r.height())),r.left,r.top,1f);
            if(dialogProgress>=0){
                float width=right-left,top=r.bottom-UiGeometry.POPUP_PADDING-UiGeometry.POPUP_ROW_HEIGHT-UiGeometry.POPUP_GAP-8f;
                rect(c,left,top,width,8,4,0x36ffffff);
                if(shownDialogProgress>0)rect(c,left,top,width*shownDialogProgress/100f,8,4,DIALOG_ACTION_BLUE);
            }
            int buttonCount=dialogButton.isEmpty()?1:2;
            float pressed=press.value;
            for(int i=0;i<buttonCount;i++){
                float selected=i==0?1f-dialogChoice.value:dialogChoice.value;
                RectF buttonRect=dialogButtonRect(r,i);
                float x=buttonRect.left,by=buttonRect.top,w=buttonRect.width(),radius=UiGeometry.POPUP_ROW_RADIUS;
                float zoom=UiGeometry.popupItemScale(selected,i==dialogPressedIndex?pressed:0f);
                int button=c.save();
                c.scale(zoom,zoom,buttonRect.centerX(),buttonRect.centerY());
                if(i==1){
                    rect(c,x,by,w,UiGeometry.POPUP_ROW_HEIGHT,radius,destructiveDialog?AppleColors.RED:DIALOG_ACTION_BLUE);
                    glassMaterials.drawRim(c,x,by,w,UiGeometry.POPUP_ROW_HEIGHT,radius,1);
                }else glassMaterials.drawItem(c,x,by,w,UiGeometry.POPUP_ROW_HEIGHT,radius,1f);
                int ink=fg();
                String label=i==0?(buttonCount==1?"Đóng":"Hủy"):dialogButton;
                menuBitmap(c,dialogButtonBitmap(label,Math.round(w),ink),x,by,1f);
                c.restoreToCount(button);
            }
            c.restoreToCount(save);
        }
        private int connectionColor(int state){return state==2?accent():state==1?0xffffcd72:0xffb9c0cb;}
        private String connectionLabel(int state){return state==2?"Đã kết nối":state==1?"Chưa kết nối":"Đã tắt";}
        private void headerHold(){
            if(uiSounds!=null)uiSounds.press();
            if(headerSelection==0)launchSystem(new Intent(Settings.ACTION_WIFI_SETTINGS),"Không mở được cài đặt Wi-Fi");
            
            else if(headerSelection==2)launchSystem(new Intent(android.media.tv.TvInputManager.ACTION_SETUP_INPUTS),"Hệ thống không cung cấp cài đặt đầu vào");
            else openUpdateDialog();
        }
        private void activateHeader(){
            if(uiSounds!=null)uiSounds.press();
            if(headerSelection==0){if(menu!=null&&menu.sourceHeader==0)closeMenu();else openWifiMenu();}
            
            else if(headerSelection==2){if(menu!=null&&menu.sourceHeader==2)closeMenu();else openInputMenu();}
            else openLauncherSettings();
            refreshControlStates();invalidate();
        }
        private void openUpdateDialog(){
            if(updater.state()==LauncherUpdate.State.IDLE||updater.state()==LauncherUpdate.State.CHECK_FAILED
                ||updater.state()==LauncherUpdate.State.CURRENT)updater.check();
            renderUpdateDialog();
        }
        private void onUpdateChanged(){
            if(!updateDialog)return;
            if(dialogProgress>=0){
                if(updater.state()==LauncherUpdate.State.DOWNLOADING){
                    dialogProgress=updater.progress();invalidate();return;
                }
                if(updater.state()==LauncherUpdate.State.READY){
                    dialogProgress=100;invalidate();return;
                }
            }
            renderUpdateDialog();
        }
        private void renderUpdateDialog(){
            String title="Cập nhật pdmvOS",body,button="";
            Runnable action=()->{};
            switch(updater.state()){
                case IDLE, CHECKING -> body="Đang kiểm tra bản phát hành…";
                case CURRENT -> body="Chưa có bản mới hơn "+installedVersion()+".";
                case AVAILABLE -> {
                    body="Đã có bản "+updater.version()+".";
                    button="Tải xuống";
                    action=()->{updater.download();renderUpdateDialog();};
                }
                case DOWNLOADING -> body="Đang tải bản "+updater.version()+"…";
                case VERIFYING -> body="Đang kiểm tra lại tệp trước khi cài…";
                case INSTALLING -> body="Đang chờ trình cài đặt Android.";
                case READY -> {
                    title="Sẵn sàng cài đặt";
                    if(getPackageManager().canRequestPackageInstalls()){
                        body="Bản "+updater.version()+" đã được xác minh. Xác nhận cài đặt trên màn hình Android.";
                        button="Cài đặt";
                    }else{
                        body="Trong Cài đặt TV, cho phép pdmvOS cài ứng dụng rồi quay lại mục cập nhật.";
                        button="Mở cài đặt";
                    }
                    action=MainActivity.this::installLauncherUpdate;
                }
                case CHECK_FAILED -> {
                    body=updater.failure();
                    button="Thử lại";
                    action=()->{updater.check();renderUpdateDialog();};
                }
                case DOWNLOAD_FAILED -> {
                    body=updater.failure();
                    button="Kiểm tra lại";
                    action=()->{updater.check();renderUpdateDialog();};
                }
                default -> throw new IllegalStateException();
            }
            showDialog(title,body,button,action);
            updateDialog=true;
            if(updater.state()==LauncherUpdate.State.DOWNLOADING)dialogProgress=updater.progress();
        }
        private void setWifi(boolean enabled){
            if(controls.wifiTogglePending)return;
            if(!controls.setWifiEnabled(enabled))showToast("Mở cài đặt hệ thống để thay đổi Wi-Fi");
            refreshControlStates();
            handler.removeCallbacks(statusTick);handler.postDelayed(statusTick,150);
            invalidate();
        }
        private boolean wifiEventsRegistered,wifiScanPermissionAsked,wifiScanDirty;
        private long lastWifiScan;
        private final android.content.BroadcastReceiver wifiEventsReceiver=new android.content.BroadcastReceiver(){
            @Override public void onReceive(Context context,Intent intent){
                if(android.net.wifi.WifiManager.SCAN_RESULTS_AVAILABLE_ACTION.equals(intent.getAction())){
                    if(wifiMenuOpen())wifiScanDirty=true;
                }else if(intent.getIntExtra(android.net.wifi.WifiManager.EXTRA_SUPPLICANT_ERROR,-1)
                    ==android.net.wifi.WifiManager.ERROR_AUTHENTICATING)controls.failWifiConnection();
            }
        };
        private boolean wifiMenuOpen(){return menu!=null&&menu.sourceHeader==0;}
        private void requestWifiScan(boolean prompt){
            if(controls.wifi==0)return;
            boolean pie=android.os.Build.VERSION.SDK_INT<=28;
            String permission=pie?android.Manifest.permission.ACCESS_COARSE_LOCATION:android.Manifest.permission.ACCESS_FINE_LOCATION;
            if(checkSelfPermission(permission)!=android.content.pm.PackageManager.PERMISSION_GRANTED){
                if(prompt&&!wifiScanPermissionAsked){
                    wifiScanPermissionAsked=true;
                    requestPermissions(pie?new String[]{permission}:new String[]{permission,android.Manifest.permission.ACCESS_COARSE_LOCATION},WIFI_SCAN_PERMISSION);
                }
                return;
            }
            android.location.LocationManager location=getSystemService(android.location.LocationManager.class);
            if(android.os.Build.VERSION.SDK_INT>=28&&location!=null&&!location.isLocationEnabled()){
                if(prompt)showToast("Bật Vị trí để xem Wi-Fi xung quanh");
                return;
            }
            long now=android.os.SystemClock.elapsedRealtime();
            if(lastWifiScan==0||now-lastWifiScan>=15000){
                lastWifiScan=now;
                controls.scanWifi();
                wifiScanDirty=true;
            }
        }
        private void openSystemWifi(String message){
            closeMenu();
            if(message!=null)showToast(message);
            launchSystem(new Intent(Settings.ACTION_WIFI_SETTINGS),"Không mở được cài đặt Wi-Fi");
        }
        private void selectWifi(Menu m,TvControls.NearbyWifi network){
            if(network.connected()||(network.savedId()>=0&&network.savedId()==controls.connectedWifiId))return;
            if(network.savedId()>=0&&controls.connectingWifiId==network.savedId())return;
            if(network.savedId()>=0&&controls.connectWifi(network.savedId()))updateWifiIndicators(m);
            else openSystemWifi("Chọn "+network.name()+" trong cài đặt Wi-Fi");
        }
        private void openWifiMenu(){
            controls.refresh();
            RectF button=headerRect(0);
            Menu m=new Menu("Wi-Fi",button.centerX(),button.centerY());
            m.sourceHeader=0;m.selected=-1;
            settleReturnState(m.switchState,controls.wifi!=0?1f:0f);
            m.radioEnabled=controls.wifi!=0;
            settleReturnState(m.wifiBusy,controls.wifiTogglePending?1f:0f);
            m.connectedWifi=controls.connectedWifiId;m.connectingWifi=controls.connectingWifiId;
            m.add(m.radioEnabled?"Bật":"Tắt",()->setWifi(controls.wifi==0));
            addWifiRows(m,controls.nearbyWifi());
            settleReturnState(m.wifiHeight,menuHeight(m));
            showMenu(m);
            wifiScanDirty=false;
            requestWifiScan(true);
        }
        private void addWifiRows(Menu m,java.util.List<TvControls.NearbyWifi> networks){
            m.wifiNetworks=networks;
            for(TvControls.NearbyWifi network:networks)
                m.items.add(new Item(network.name(),"",()->selectWifi(m,network),network.savedId(),network.connected()));
            m.add("Mở cài đặt",()->openSystemWifi(null));
        }
        private void refreshWifiRows(Menu m){
            wifiScanDirty=false;
            java.util.List<TvControls.NearbyWifi> networks=controls.nearbyWifi();
            if(networks.equals(m.wifiNetworks))return;
            int selected=m.selected,oldFooter=m.items.size()-1;
            TvControls.NearbyWifi focused=selected>0&&selected<oldFooter?m.wifiNetworks.get(selected-1):null;
            m.items.subList(1,m.items.size()).clear();
            addWifiRows(m,networks);
            if(oldFooter!=m.items.size()-1){
                settleReturnState(m.wifiListMix,.65f);
                m.wifiListMix.aim(1f);
            }
            if(selected==oldFooter)selected=m.items.size()-1;
            else if(focused!=null){
                selected=Math.min(selected,m.items.size()-1);
                for(int i=0;i<networks.size();i++){
                    TvControls.NearbyWifi next=networks.get(i);
                    if(focused.name().equals(next.name())&&focused.security()==next.security()){selected=i+1;break;}
                }
            }
            if(selected>=0&&!m.rowEnabled(selected))selected=0;
            settleReturnState(m.scroll,UiGeometry.clamp(m.scroll.target,0f,m.items.size()-m.visibleRows()));
            m.labels.clear();prepareMenu(m);
            focusMenuRow(selected);
            if(selected>=0)settleReturnState(menuSelection,m.rowSlot(selected,m.scroll.target));
        }
        private void updateWifiIndicators(Menu m){
            if(m.connectedWifi==controls.connectedWifiId&&m.connectingWifi==controls.connectingWifiId)return;
            if(m.statusMix.value>=.5f){
                m.previousConnectedWifi=m.connectedWifi;m.previousConnectingWifi=m.connectingWifi;
            }
            m.connectedWifi=controls.connectedWifiId;m.connectingWifi=controls.connectingWifiId;
            settleReturnState(m.statusMix,0f);m.statusMix.aim(1f);invalidate();
        }
        private void updateRadioMenu(Menu m,boolean enabled){
            if(m.radioEnabled==enabled)return;
            m.radioEnabled=enabled;
            m.items.set(0,new Item(enabled?"Bật":"Tắt","",m.items.get(0).perform));
            m.switchState.aim(enabled?1f:0f);
            if(m.selected>=0&&!m.rowEnabled(m.selected))focusMenuRow(0);
            invalidate();
        }
        private boolean popupOwnsHeaderFocus(){
            return dialogAction!=null||dialogReveal.value>.001f
                ||(menu!=null&&(menu.sourceHeader>=0||menu.featureAnchor)&&menu.selected>=0);
        }
        private void moveHeader(int direction){
            int next=Math.max(0,Math.min(3,headerSelection+direction));
            if(next==1)next+=direction;
            next=Math.max(0,Math.min(3,next));
            if(next!=headerSelection&&menu!=null&&menu.sourceHeader>=0){cancelHeldInput();closeMenu();}
            headerSelection=next;updateFocus();
        }
        private void openInputMenu(){
            openInputMenu(false);
        }
        private void openInputMenu(boolean selectAirPlay){
            RectF button=headerRect(2);
            Menu m=new Menu("Đầu vào",button.centerX(),button.centerY());m.sourceHeader=2;m.selected=-1;
            if(selectAirPlay)m.selected=0;
            String receiverName=AirPlayReceiver.getInstance().getReceiverName();
            m.add("AirPlay",receiverName==null?"(Tắt)":"("+receiverName+")",this::openAirPlayModeMenu);
            for(android.media.tv.TvInputInfo input:controls.discoverInputs()){
                String name=input.loadLabel(MainActivity.this).toString();
                CharSequence custom=input.loadCustomLabel(MainActivity.this);if(custom!=null&&custom.length()>0)name=custom.toString();
                String inputName=name;
                m.add(inputName,()->showDialog("Chuyển đầu vào?", "TV sẽ chuyển sang "+inputName+".", "Chuyển",
                    ()->launchSystem(controls.inputIntent(input),"Không mở được đầu vào")));
            }
            if(m.items.isEmpty()){showToast("Không tìm thấy đầu vào nào");return;}
            showMenu(m);
        }
        private static final String[] AIRPLAY_MODES={"Màn hình và âm thanh","Chỉ màn hình","Chỉ âm thanh","Tắt"};

        private void openAirPlayModeMenu(){
            RectF button=headerRect(2);
            Menu m=new Menu("Chế độ AirPlay",button.centerX(),button.centerY());
            m.sourceHeader=2;
            m.isAirPlayModeMenu=true;
            AirPlayReceiver receiver=AirPlayReceiver.getInstance();
            int curMode=receiver.getCurrentMode();
            m.radioEnabled=curMode!=AirPlayReceiver.MODE_OFF;
            settleReturnState(m.switchState,m.radioEnabled?1f:0f);
            m.checked=m.radioEnabled?curMode+1:-1;
            m.add(m.radioEnabled?"Bật":"Tắt",()->{
                if(receiver.getCurrentMode()==AirPlayReceiver.MODE_OFF){
                    int previous=prefs.getInt("airplay_last_active_mode",AirPlayReceiver.MODE_ALL);
                    setAirPlayMode(Math.max(0,Math.min(previous,AirPlayReceiver.MODE_OFF-1)));
                }else setAirPlayMode(AirPlayReceiver.MODE_OFF);
            });
            for(int i=0;i<AirPlayReceiver.MODE_OFF;i++){
                int mode=i;
                m.add(AIRPLAY_MODES[i],()->setAirPlayMode(mode));
            }
            showMenu(m);
        }
        private void setAirPlayMode(int mode){
            AirPlayReceiver receiver=AirPlayReceiver.getInstance();
            if(!receiver.start(MainActivity.this,mode)){
                syncAirPlayMenu();
                showToast("AirPlay · Không thể bật");
                return;
            }
            prefs.edit().putInt("airplay_mode",mode).apply();
            if(mode!=AirPlayReceiver.MODE_OFF)prefs.edit().putInt("airplay_last_active_mode",mode).apply();
            syncAirPlayMenu();
            showToast("AirPlay · "+AIRPLAY_MODES[mode]);
            invalidate();
        }
        private void syncAirPlayMenu(){
            if(menu==null||!menu.isAirPlayModeMenu)return;
            AirPlayReceiver receiver=AirPlayReceiver.getInstance();
            int mode=receiver.getCurrentMode();
            updateRadioMenu(menu,mode!=AirPlayReceiver.MODE_OFF);
            int checked=mode==AirPlayReceiver.MODE_OFF?-1:mode+1;
            if(menu.checked!=checked){
                if(menu.statusMix.value>=.5f)menu.previousChecked=menu.checked;
                menu.checked=checked;
                settleReturnState(menu.statusMix,0f);menu.statusMix.aim(1f);
            }
        }
        void updateAirPlayState(int state,int width,int height,int session){
            if(state==AirPlayReceiver.CONNECTING||state==AirPlayReceiver.PLAYING){
                if(!airPlayDisplayVisible||session!=airPlaySession){
                    closeAirPlayDisplay();
                    airPlaySession=session;
                    openAirPlayDisplay();
                    if(!resumed){
                        airPlayReturningFromApp=true;
                        // SurfaceView can only sit above its own window. Bring the
                        // launcher task forward once when this session starts.
                        Intent showAirPlay=new Intent(MainActivity.this,MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(showAirPlay);
                    }
                }
                if(state==AirPlayReceiver.PLAYING){
                    if(width>0&&height>0){airPlayWidth=width;airPlayHeight=height;}
                    airPlayFrameReady=true;
                    invalidate();
                }
            }else{
                closeAirPlayDisplay();
                if(state==AirPlayReceiver.FAILED){
                    if(session>=0)AirPlayReceiver.getInstance().disconnect(MainActivity.this);
                    showToast("AirPlay · Không nhận được hình");
                }
            }
        }
        private void openAirPlayDisplay(){
            airPlayDisplayVisible=true;
            holdAirPlayWifi();
            appsRequested=false;appsNeedsHome=false;
            cancelHeldInput();
            menu=null;closingMenu=null;
            if(dialogAction!=null)dismissDialog();
            settleReturnState(menuReveal,0f);settleReturnState(menuContent,0f);
            clearToast();
            if(airPlaySurface==null){
                airPlayMatte=new View(MainActivity.this);
                airPlayMatte.setBackgroundColor(Color.BLACK);
                airPlayMatte.setVisibility(View.GONE);
                addView(airPlayMatte,new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
                airPlaySurface=new AirPlaySurface();
                airPlaySurface.setKeepScreenOn(true);
                airPlaySurface.setVisibility(View.GONE);
                addView(airPlaySurface,new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT));
            }
            airPlaySurface.setTranslationX(getWidth());
            airPlaySurface.setVisibility(View.VISIBLE);
        }
        void leaveAirPlayDisplay(){
            closeAirPlayDisplay();
            AirPlayReceiver.getInstance().disconnect(MainActivity.this);
        }
        void closeAirPlayDisplay(){
            if(!airPlayDisplayVisible)return;
            airPlayToastGeneration++;
            airPlayDisplayVisible=false;airPlayFrameVisible=false;
            airPlayFrameReady=false;airPlayReturningFromApp=false;
            handler.removeCallbacks(airPlayEntranceFallback);
            if(airPlayWifiLock!=null){
                try{if(airPlayWifiLock.isHeld())airPlayWifiLock.release();}
                catch(RuntimeException unavailable){Log.w("AirPlayReceiver","Wi-Fi lock release unavailable",unavailable);}
                airPlayWifiLock=null;
            }
            clearToast();
            if(airPlayToastFrame!=null){airPlayToastFrame.recycle();airPlayToastFrame=null;}
            airPlayToastSourceSession=0;airPlayToastBackground=null;airPlayToastUnderlay.setShader(null);
            airPlaySurface.setVisibility(View.GONE);
            airPlayMatte.setVisibility(View.GONE);
            AirPlayReceiver.getInstance().setSurface(null);
            invalidate();
        }
        private void holdAirPlayWifi(){
            android.net.wifi.WifiManager wifi=getApplicationContext().getSystemService(android.net.wifi.WifiManager.class);
            if(wifi==null)return;
            int mode=android.os.Build.VERSION.SDK_INT>=29?android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY:
                android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF;
            try{
                android.net.wifi.WifiManager.WifiLock lock=wifi.createWifiLock(mode,"pdmvOS:AirPlay");
                lock.acquire();
                airPlayWifiLock=lock;
            }catch(RuntimeException unavailable){Log.w("AirPlayReceiver","AirPlay Wi-Fi lock unavailable",unavailable);}
        }
        @Override protected void onMeasure(int widthSpec,int heightSpec){
            super.onMeasure(widthSpec,heightSpec);
            if(airPlaySurface!=null){
                int w=MeasureSpec.makeMeasureSpec(getMeasuredWidth(),MeasureSpec.EXACTLY);
                int h=MeasureSpec.makeMeasureSpec(getMeasuredHeight(),MeasureSpec.EXACTLY);
                airPlayMatte.measure(w,h);
                airPlaySurface.measure(w,h);
            }
        }
        @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
            super.onLayout(changed,left,top,right,bottom);
            if(airPlaySurface!=null){
                airPlayMatte.layout(0,0,right-left,bottom-top);
                airPlaySurface.layout(0,0,right-left,bottom-top);
                if(!airPlayFrameVisible)airPlaySurface.setTranslationX(right-left);
                updateAirPlayTransform();
            }
        }
        private void scheduleAirPlayEntranceFallback(){
            if(!airPlayReturningFromApp)return;
            handler.removeCallbacks(airPlayEntranceFallback);
            airPlayEntranceDeadline=android.os.SystemClock.uptimeMillis()+500;
            handler.postAtTime(airPlayEntranceFallback,airPlayEntranceDeadline);
        }
        private final class AirPlaySurface extends android.widget.FrameLayout {
            // Buffer resolution remains independent of the animated View geometry.
            private final SurfaceView videoSurface;
            private int bufferWidth,bufferHeight;
            AirPlaySurface(){
                super(MainActivity.this);
                videoSurface=new SurfaceView(MainActivity.this);
                videoSurface.getHolder().addCallback(new SurfaceHolder.Callback(){
                    @Override public void surfaceCreated(SurfaceHolder holder){
                        if(airPlayDisplayVisible)AirPlayReceiver.getInstance().setSurface(holder.getSurface());
                    }
                    @Override public void surfaceChanged(SurfaceHolder holder,int format,int w,int h){}
                    @Override public void surfaceDestroyed(SurfaceHolder holder){AirPlayReceiver.getInstance().setSurface(null);}
                });
                addView(videoSurface,new android.widget.FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT,LayoutParams.MATCH_PARENT,Gravity.CENTER));
            }
            @Override protected void onVisibilityChanged(View changedView,int visibility){
                super.onVisibilityChanged(changedView,visibility);
                if(changedView==this&&visibility==View.VISIBLE&&airPlayDisplayVisible&&videoSurface!=null
                    &&videoSurface.getHolder().getSurface().isValid())AirPlayReceiver.getInstance().setSurface(videoSurface.getHolder().getSurface());
            }
            void updateFrame(){
                int w=getWidth(),h=getHeight();if(w<=0||h<=0)return;
                if(bufferWidth!=airPlayWidth||bufferHeight!=airPlayHeight){
                    bufferWidth=airPlayWidth;bufferHeight=airPlayHeight;
                    videoSurface.getHolder().setFixedSize(bufferWidth,bufferHeight);
                }
                float fit=Math.min((float)w/airPlayWidth,(float)h/airPlayHeight);
                int baseW=Math.max(1,Math.round(fit*airPlayWidth)),baseH=Math.max(1,Math.round(fit*airPlayHeight));
                android.widget.FrameLayout.LayoutParams params=(android.widget.FrameLayout.LayoutParams)videoSurface.getLayoutParams();
                if(params.width!=baseW||params.height!=baseH){params.width=baseW;params.height=baseH;videoSurface.setLayoutParams(params);}
                setTranslationY(0f);setScaleX(1f);setScaleY(1f);
            }
        }
        private void updateAirPlayTransform(){
            if(airPlaySurface==null)return;
            float w=airPlaySurface.getWidth(),h=airPlaySurface.getHeight();
            if(w<=0||h<=0)return;
            airPlayMatte.setAlpha(1f);
            airPlaySurface.updateFrame();
        }
        private void clearToast(){
            handler.removeCallbacks(airPlayToastRefresh);
            handler.removeCallbacks(hideToast);
            settleReturnState(toastReveal,0f);
            toastMessage="";previousToast="";
            invalidateToastBackdrop();
        }
        private final SpringValue clockWidth=new SpringValue(0,240,31),clockChange=new SpringValue(1,180,26.8f);
        private String shownClock="",previousClock="";
        private final float[] clockAnim=new float[7];
        private static final float HEADER_BUTTON=54f,HEADER_PAD=8f,HEADER_TOP=UiGeometry.HEADER_TOP,HEADER_HEIGHT=70f,NETWORK_WIDTH=130f;
        private static final float CLOCK_TEXT_PADDING=22.5f,SETTINGS_WIDTH=2f*HEADER_PAD+HEADER_BUTTON;
        private final Rect clockGlyphBounds=new Rect();
        private final Path clockInkPath=new Path();
        private final RectF clockInkBounds=new RectF();
        private final class ClockMetrics {
            String text="";
            final Rect glyph=new Rect();
            final RectF ink=new RectF();
            float[] advances=new float[0];
        }
        private final android.util.LruCache<String,ClockMetrics> clockMetrics=new android.util.LruCache<>(8);
        private ClockMetrics measureClock(String value){
            String norm=normalizedText(value);
            ClockMetrics cached=clockMetrics.get(norm);
            if(cached==null){
                cached=new ClockMetrics();cached.text=norm;configureTextPaint(measurePaint,32,false);
                measurePaint.getTextBounds(norm,0,norm.length(),cached.glyph);
                clockInkPath.reset();measurePaint.getTextPath(norm,0,norm.length(),0,0,clockInkPath);
                clockInkPath.computeBounds(cached.ink,true);
                int n=norm.length();
                cached.advances=new float[n+1];
                for(int i=1;i<=n;i++)cached.advances[i]=measurePaint.measureText(norm,0,i);
                clockMetrics.put(norm,cached);
            }
            clockGlyphBounds.set(cached.glyph);clockInkBounds.set(cached.ink);
            return cached;
        }
        private float desiredClockWidth(){
            measureClock(clock());
            return clockGlyphBounds.width()+2f*CLOCK_TEXT_PADDING;
        }
        private void drawClockTime(Canvas c,String value,float left,float right){
            // Identical glyph/ink geometry; construct outlines only when the text changes.
            measureClock(value);
            float origin=(left+right-clockInkBounds.width())*.5f-clockInkBounds.left;
            text(c,value,origin,100,32,clockInk,false,Paint.Align.LEFT);
        }
        private void drawClockRun(Canvas c,String text,int start,int end,float x,float y,float scale,float alpha,float pivotX){
            if(start>=end||alpha<=.002f)return;
            configureTextPaint(paint,32,false);
            paint.setColor(clockInk);
            paint.setAlpha(Math.round(Color.alpha(clockInk)*UiGeometry.clamp(alpha*textOpacity,0f,1f)));
            paint.setTextAlign(Paint.Align.LEFT);
            if(Math.abs(scale-1f)<.001f){
                c.drawText(text,start,end,x,y,paint);
            }else{
                int s=c.save();
                c.scale(scale,scale,pivotX,y-11f);
                c.drawText(text,start,end,x,y,paint);
                c.restoreToCount(s);
            }
        }
        private void drawChangedClockRun(
                Canvas c,
                String a,int aStart,int aEnd,float oldOrigin,ClockMetrics oldM,
                String b,int bStart,int bEnd,float newOrigin,ClockMetrics newM,
                float[] anim){
            float posT=anim[0];
            float oldLeft=oldOrigin+oldM.advances[aStart];
            float oldW=oldM.advances[aEnd]-oldM.advances[aStart];
            float newLeft=newOrigin+newM.advances[bStart];
            float newW=newM.advances[bEnd]-newM.advances[bStart];
            float center=(oldLeft+oldW*.5f)+((newLeft+newW*.5f)-(oldLeft+oldW*.5f))*posT;
            if(aEnd>aStart&&anim[3]>.002f){
                drawClockRun(c,a,aStart,aEnd,center-oldW*.5f,100f+anim[1],anim[2],anim[3],center);
            }
            if(bEnd>bStart&&anim[6]>.002f){
                drawClockRun(c,b,bStart,bEnd,center-newW*.5f,100f+anim[4],anim[5],anim[6],center);
            }
        }
        private void drawClockTransition(Canvas c,String prevRaw,String nextRaw,float left,float right,float progress){
            if(prevRaw==null||prevRaw.isEmpty()||prevRaw.equals(nextRaw)||progress>=.999f){
                textOpacity=1f;drawClockTime(c,nextRaw,left,right);return;
            }
            if(progress<=.001f){
                textOpacity=1f;drawClockTime(c,prevRaw,left,right);return;
            }
            ClockMetrics oldM=measureClock(prevRaw);
            float oldOrigin=(left+right-oldM.ink.width())*.5f-oldM.ink.left;
            ClockMetrics newM=measureClock(nextRaw);
            float newOrigin=(left+right-newM.ink.width())*.5f-newM.ink.left;
            String a=oldM.text,b=newM.text;
            int aLen=a.length(),bLen=b.length();
            int aTimeEnd=0;while(aTimeEnd<aLen&&a.charAt(aTimeEnd)!=' ')aTimeEnd++;
            int bTimeEnd=0;while(bTimeEnd<bLen&&b.charAt(bTimeEnd)!=' ')bTimeEnd++;
            int aDateStart=aTimeEnd;while(aDateStart<aLen&&a.charAt(aDateStart)==' ')aDateStart++;
            int bDateStart=bTimeEnd;while(bDateStart<bLen&&b.charAt(bDateStart)==' ')bDateStart++;
            int aDateLen=aLen-aDateStart,bDateLen=bLen-bDateStart;
            int dPref=0,maxPref=Math.min(aDateLen,bDateLen);
            while(dPref<maxPref&&a.charAt(aDateStart+dPref)==b.charAt(bDateStart+dPref))dPref++;
            int dSuf=0,maxSuf=Math.min(aDateLen-dPref,bDateLen-dPref);
            while(dSuf<maxSuf&&a.charAt(aLen-1-dSuf)==b.charAt(bLen-1-dSuf))dSuf++;
            int aMidLen=aDateLen-dPref-dSuf,bMidLen=bDateLen-dPref-dSuf;
            int totalSlots=0;
            if(aTimeEnd==bTimeEnd){
                for(int i=0;i<aTimeEnd;i++)if(a.charAt(i)!=b.charAt(i))totalSlots++;
            }else{
                totalSlots++;
            }
            if(aMidLen>0||bMidLen>0){
                if(aMidLen==bMidLen&&aMidLen<=4){
                    for(int k=0;k<aMidLen;k++)if(a.charAt(aDateStart+dPref+k)!=b.charAt(bDateStart+dPref+k))totalSlots++;
                }else{
                    totalSlots++;
                }
            }
            totalSlots=Math.max(1,totalSlots);
            int slot=0;
            MotionProfile.clockCharTransition(progress,0,totalSlots,20f,clockAnim);
            float posT=clockAnim[0];
            textOpacity=1f;
            if(aTimeEnd==bTimeEnd){
                for(int i=0;i<aTimeEnd;i++){
                    if(a.charAt(i)==b.charAt(i)){
                        int j=i+1;
                        while(j<aTimeEnd&&a.charAt(j)==b.charAt(j))j++;
                        float oldX=oldOrigin+oldM.advances[i],newX=newOrigin+newM.advances[i];
                        drawClockRun(c,b,i,j,oldX+(newX-oldX)*posT,100f,1f,1f,0f);
                        i=j-1;
                    }else{
                        MotionProfile.clockCharTransition(progress,slot++,totalSlots,20f,clockAnim);
                        drawChangedClockRun(c,a,i,i+1,oldOrigin,oldM,b,i,i+1,newOrigin,newM,clockAnim);
                    }
                }
            }else{
                MotionProfile.clockCharTransition(progress,slot++,totalSlots,20f,clockAnim);
                drawChangedClockRun(c,a,0,aTimeEnd,oldOrigin,oldM,b,0,bTimeEnd,newOrigin,newM,clockAnim);
            }
            if(aMidLen==0&&bMidLen==0){
                if(bDateLen>0){
                    float oldX=oldOrigin+oldM.advances[aDateStart],newX=newOrigin+newM.advances[bDateStart];
                    drawClockRun(c,b,bDateStart,bLen,oldX+(newX-oldX)*posT,100f,1f,1f,0f);
                }
            }else{
                if(dPref>0){
                    float oldX=oldOrigin+oldM.advances[aDateStart],newX=newOrigin+newM.advances[bDateStart];
                    drawClockRun(c,b,bDateStart,bDateStart+dPref,oldX+(newX-oldX)*posT,100f,1f,1f,0f);
                }
                if(aMidLen==bMidLen&&aMidLen<=4){
                    for(int k=0;k<aMidLen;k++){
                        int ai=aDateStart+dPref+k,bi=bDateStart+dPref+k;
                        if(a.charAt(ai)==b.charAt(bi)){
                            float oldX=oldOrigin+oldM.advances[ai],newX=newOrigin+newM.advances[bi];
                            drawClockRun(c,b,bi,bi+1,oldX+(newX-oldX)*posT,100f,1f,1f,0f);
                        }else{
                            MotionProfile.clockCharTransition(progress,slot++,totalSlots,20f,clockAnim);
                            drawChangedClockRun(c,a,ai,ai+1,oldOrigin,oldM,b,bi,bi+1,newOrigin,newM,clockAnim);
                        }
                    }
                }else{
                    MotionProfile.clockCharTransition(progress,slot++,totalSlots,20f,clockAnim);
                    drawChangedClockRun(c,a,aDateStart+dPref,aLen-dSuf,oldOrigin,oldM,b,bDateStart+dPref,bLen-dSuf,newOrigin,newM,clockAnim);
                }
                if(dSuf>0){
                    int ai=aLen-dSuf,bi=bLen-dSuf;
                    float oldX=oldOrigin+oldM.advances[ai],newX=newOrigin+newM.advances[bi];
                    drawClockRun(c,b,bi,bLen,oldX+(newX-oldX)*posT,100f,1f,1f,0f);
                }
            }
        }
        private float clockPillWidth(){if(clockWidth.value<=0){clockWidth.value=desiredClockWidth();clockWidth.aim(clockWidth.value);shownClock=clock();}return clockWidth.value;}
        private RectF headerRect(int index){
            float right=UiGeometry.DOCK_LEFT+UiGeometry.DOCK_WIDTH;
            float networkLeft=right-SETTINGS_WIDTH-18-NETWORK_WIDTH;
            float x=index==0?networkLeft+HEADER_PAD:index==2?networkLeft+HEADER_PAD+60:right-HEADER_PAD-HEADER_BUTTON;
            return new RectF(x,HEADER_TOP+HEADER_PAD,x+HEADER_BUTTON,HEADER_TOP+HEADER_PAD+HEADER_BUTTON);
        }
        private int headerHit(float x,float y){for(int i:new int[]{0,2,3})if(headerRect(i).contains(x,y))return i;return -1;}
        private Bitmap headerContrastSource;
        private final int networkInk=Color.WHITE,clockInk=Color.WHITE;
        private final int[] controlFocusTint={0xff8c9198,0xff8c9198,0xff8c9198,0xff8c9198};
        private final int[] controlSamples=new int[5],morphSamples=new int[32];
        private int contrastClockWidth=-1;
        private void updateControlMaterial(Bitmap source,int index){
            RectF r=headerRect(index);
            for(int i=0;i<5;i++){
                float dx=i==1?-12:i==2?12:0,dy=i==3?-12:i==4?12:0;
                int x=Math.max(0,Math.min(source.getWidth()-1,Math.round((r.centerX()+dx)*source.getWidth()/1920f)));
                int y=Math.max(0,Math.min(source.getHeight()-1,Math.round((r.centerY()+dy)*source.getHeight()/1080f)));
                controlSamples[i]=source.getPixel(x,y);
            }
            controlFocusTint[index]=ArtworkDetector.controlFocusTint(controlSamples);
        }
        private int headerWifiColor(int state,float focus){return connectionColor(state);}
        private void drawHeader(Canvas c,float opacity){
            glassMaterials.setNativeOffsetY(-150f*(1f-startupReveal.value));
            try{drawHeaderContent(c,opacity);}finally{glassMaterials.setNativeOffsetY(0);}
        }
        private void drawHeaderContent(Canvas c,float opacity){
            glassMaterials.beginSurface(c);
            int saved=opacity>=.999f?c.save():c.saveLayerAlpha(0,0,1920,170,(int)(255*opacity),Canvas.ALL_SAVE_FLAG);

            float right=UiGeometry.DOCK_LEFT+UiGeometry.DOCK_WIDTH,cw=clockPillWidth(),clockLeft=UiGeometry.DOCK_LEFT;
            RectF wifi=headerRect(0);
            Bitmap contrast=wallpapers.full();
            if(contrast!=null&&contrast!=headerContrastSource){
                headerContrastSource=contrast;contrastClockWidth=Math.round(cw);
                Bitmap local=wallpapers.frost(1)!=null?wallpapers.frost(1):contrast;
                for(int index:new int[]{0,2,3})updateControlMaterial(local,index);
            }
            stretchHeaderPill(c,wifi.left-HEADER_PAD,NETWORK_WIDTH,edgeHeader==0||edgeHeader==2);
            stretchHeaderPill(c,clockLeft,cw,false);
            stretchHeaderPill(c,right-SETTINGS_WIDTH,SETTINGS_WIDTH,edgeHeader==3);
            int clockText=c.save();c.clipRect(clockLeft+8f,HEADER_TOP+6f,clockLeft+cw-8f,HEADER_TOP+HEADER_HEIGHT-6f);
            drawClockTransition(c,previousClock,shownClock,clockLeft,clockLeft+cw,UiGeometry.clamp(clockChange.value,0f,1f));
            textOpacity=1;c.restoreToCount(clockText);
            for(int i:new int[]{0,2,3}){
                RectF r=headerRect(i);int button=c.save();
                glassMaterials.setLiveRims(edgeRegion==2 && edgeHeader==i && edgeDeformed());
                if(edgeRegion==2 && edgeHeader==i)stretchEdge(c,r,.035f);
                float z=popupOwnsHeaderFocus()?0f:UiGeometry.clamp(headerButtonFocus[i].value,0,1),scale=1+.12f*z-.065f*headerPress.value*z;
                c.scale(scale,scale,r.centerX(),r.centerY());
                material(c,r.left,r.top,HEADER_BUTTON,HEADER_BUTTON,HEADER_BUTTON/2f,1);
                glassMaterials.drawFocusedControl(c,r.left,r.top,HEADER_BUTTON,z,controlFocusTint[i]);
                if(i==0){
                    float change=UiGeometry.clamp(radioChange.value,0,1);
                    int oldColor=headerWifiColor(previousWifi,z),newColor=headerWifiColor(controls.wifi,z);
                    int color=Color.rgb(Math.round(Color.red(oldColor)+(Color.red(newColor)-Color.red(oldColor))*change),
                        Math.round(Color.green(oldColor)+(Color.green(newColor)-Color.green(oldColor))*change),
                        Math.round(Color.blue(oldColor)+(Color.blue(newColor)-Color.blue(oldColor))*change));
                    c.scale(1.18f,1.18f,r.centerX(),r.centerY());
                    drawWifiSignal(c,r.centerX(),r.centerY(),3,color,1f);
                }else drawSolar(c,i==2?"input":"settings",r.centerX(),r.centerY(),29,Color.WHITE);
                glassMaterials.setLiveRims(false);c.restoreToCount(button);
            }
            c.restoreToCount(saved);
        }
        private Locale clockLocale;
        private SimpleDateFormat clockFormatter;
        private String formatClock(Date now){
            Locale locale=Locale.getDefault();
            if(clockFormatter==null||!locale.equals(clockLocale)){
                String datePattern=android.text.format.DateFormat.getBestDateTimePattern(locale,"EEE d MMM");
                clockFormatter=new SimpleDateFormat((prefs.getBoolean("clock_12h",false)?"hh:mm a":"HH:mm")+"   "+datePattern,locale);clockLocale=locale;
            }
            clockFormatter.setTimeZone(java.util.TimeZone.getDefault());
            return clockFormatter.format(now);
        }
        private String clock(){return clockCache;}
        private void drawDock(Canvas c,float top,float progress){
            float left=UiGeometry.DOCK_LEFT,width=UiGeometry.DOCK_WIDTH;
            float height=UiGeometry.DOCK_HEIGHT,r=UiGeometry.DOCK_RADIUS;
            float pad=UiGeometry.DOCK_PADDING;
            int dockSave=c.save();
            glassMaterials.setLiveRims(edgeRegion==1 && edgeTile!=null && catalog.dock.contains(edgeTile) && edgeDeformed());
            if(edgeRegion==1 && edgeTile!=null && catalog.dock.contains(edgeTile))
                stretchEdge(c,new RectF(left,top,left+width,top+height),.0045f);
            glass(c,left,top,width,height,r);
            glassMaterials.setLiveRims(false);c.restoreToCount(dockSave);
            boolean dockSelected=(page==0&&!focusHeader)||(page==1&&focusDrawerDock);
            if(nativeTiles)return;
            for(int i=0;i<catalog.dock.size();i++){
                Tile tile=catalog.dock.get(i);
                float cx=UiGeometry.centerX(i)+tile.offsetX.value;
                float cy=top+pad+UiGeometry.TILE_MAX_HEIGHT/2f+tile.offsetY.value;
                if(tile.traveling)continue;
                drawTile(c,tile,cx,cy,tile.scale.value,
                    (dockSelected&&i==dockFocus)?tilePress.value:0f,true);
            }
        }
        private static final int TILE_BITMAP_W=504, TILE_BITMAP_H=284;
        private final ArrayList<Tile> artworkWarmOrder=new ArrayList<>();

        /** Draw Android Drawable on the UI thread in bounded increments, after the first
         * frame. Many vendor/animated/vector banner implementations are not thread-safe;
         * rendering them on a background thread yielded background-only app tiles on Sony.
         * Preprocessing is progressive and never part of the drawing loop. */
        private Bitmap prepareTileBitmap(Tile tile){
            tile.artworkKind=0;
            Bitmap out=Bitmap.createBitmap(TILE_BITMAP_W,TILE_BITMAP_H,Bitmap.Config.ARGB_8888);
            Canvas surface=new Canvas(out);
            if(tile.packageName==null){
                int saved=surface.save();surface.scale(TILE_BITMAP_W/UiGeometry.TILE_MAX_WIDTH,TILE_BITMAP_H/UiGeometry.TILE_MAX_HEIGHT);
                glassMaterials.beginCapture();
                try{drawShortcut(surface,tile,UiGeometry.TILE_MAX_WIDTH/2f,UiGeometry.TILE_MAX_HEIGHT/2f,0,0,UiGeometry.TILE_MAX_WIDTH,UiGeometry.TILE_MAX_HEIGHT);}
                finally{glassMaterials.endCapture();surface.restoreToCount(saved);}
                return out;
            }
            surface.drawColor(0xff34343d);
            boolean detail=drawArtworkDrawable(surface,out,tile.artwork,tile.banner,tile.packageName);
            if(!detail && tile.packageName!=null){
                try{
                    Drawable icon=getPackageManager().getApplicationIcon(tile.packageName);
                    if(icon!=null){
                        tile.artworkKind=1;
                        // The primary banner often contains just a flat brand background.
                        // Replace it with a known, independent application icon instead.
                        surface.drawColor(0xff34343d);
                        detail=drawArtworkDrawable(surface,out,icon,false,tile.packageName);
                    }
                }catch(Throwable e){Log.w(TAG,"Icon fallback unavailable: "+tile.id,e);}
            }
            if(!detail){tile.artworkKind=2;drawArtworkLabelFallback(surface,out,tile.label);}
            Log.d(TAG,"artwork.ready id="+tile.id+" detail="+detail);
            return out; // Source stays rectangular until its one-time antialiased texture preparation.
        }
        private boolean drawArtworkDrawable(Canvas surface,Bitmap output,Drawable supplied,boolean requestedBanner,String tileResourcePackage){
            if(supplied==null)return false;
            try{
                Drawable drawable=supplied;
                Drawable.ConstantState state=supplied.getConstantState();
                if(state!=null){
                    try{drawable=state.newDrawable(
                        getPackageManager().getResourcesForApplication(tileResourcePackage)).mutate();}
                    catch(Throwable cloneError){drawable=state.newDrawable().mutate();}
                }
                int iw=drawable.getIntrinsicWidth(),ih=drawable.getIntrinsicHeight();
                boolean wide=requestedBanner || (iw>0 && ih>0 && (float)iw/ih>1.35f);
                ArtworkLayout.Bounds fit=ArtworkLayout.fit(iw,ih,TILE_BITMAP_W,TILE_BITMAP_H,wide);
                float cx=TILE_BITMAP_W/2f, cy=TILE_BITMAP_H/2f;
                float dw=fit.width(),dh=fit.height();
                drawable.setBounds(Math.round(cx-dw/2f),Math.round(cy-dh/2f),
                    Math.round(cx+dw/2f),Math.round(cy+dh/2f));
                if(drawable instanceof BitmapDrawable){
                    ((BitmapDrawable)drawable).setFilterBitmap(true);
                    ((BitmapDrawable)drawable).setAntiAlias(true);
                }
                drawable.draw(surface);
                return hasVisibleCentralArtwork(output);
            }catch(Throwable error){Log.w(TAG,"Cannot render drawable",error);return false;}
        }
        /** Detect a logo in the middle rather than mistaking a non-uniform/gradient
         * banner background for a successful logo. Based on light/color contrast against
         * the four outside corners; intentionally conservative to show a text fallback. */
        private boolean hasVisibleCentralArtwork(Bitmap bitmap){
            int detail=NativeCore.artworkBitmapDetail(bitmap);
            return detail>=0?detail!=0:ArtworkDetector.hasDetail(bitmap.getWidth(),bitmap.getHeight(),bitmap::getPixel);
        }
        private void drawArtworkLabelFallback(Canvas canvas,Bitmap image,String title){
            Paint label=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.SUBPIXEL_TEXT_FLAG);
            label.setTypeface(semibold);
            int textColor=Color.WHITE;
            label.setColor(textColor);
            label.setTextAlign(Paint.Align.CENTER);
            label.setTextSize(49f);
            label.setShadowLayer(2.5f,0f,1f,0xb3000000);
            String safe=title==null?"Ứng dụng":Normalizer.normalize(title,Normalizer.Form.NFC);
            if(safe.length()>28)safe=safe.substring(0,27)+"…";
            while(label.measureText(safe)>TILE_BITMAP_W-58 && label.getTextSize()>22f)
                label.setTextSize(label.getTextSize()-2f);
            canvas.drawText(safe,TILE_BITMAP_W/2f,TILE_BITMAP_H/2f-(label.ascent()+label.descent())/2f,label);
        }
        private void rebuildArtworkWarmOrder(){
            artworkWarmOrder.clear();
            if(returningTile!=null)artworkWarmOrder.add(returningTile);
            for(Tile tile:catalog.dock)if(!artworkWarmOrder.contains(tile))artworkWarmOrder.add(tile);
            for(Tile tile:catalog.grid)if(!artworkWarmOrder.contains(tile))artworkWarmOrder.add(tile);
            for(Tile tile:catalog.all)if(tile.isEmpty()&&!artworkWarmOrder.contains(tile))artworkWarmOrder.add(tile);
        }
        private int artworkCursor=0;
        private boolean artworkWarmScheduled=false;
        private boolean artworkWorkPending;
        private final Runnable artworkStep=new Runnable(){
            @Override public void run(){
                if(!resumed||!artworkWarmScheduled||catalog==null||artworkWorkPending)return;
                SpringValue focused=tileFocus.selected();
                if(launchingTile!=null||returningTile!=null&&(!returnWaiting||returningTile.image!=null)){
                    // While waiting for the Home window, only the source texture
                    // is essential. Other drawable decoding can occupy the same
                    // VSYNC that starts the return and dirty its backdrop cache.
                    handler.postDelayed(this,120);return;
                }
                if(startupStarted&&startupReveal.busy()||holdingOK||moveMode||menu!=null||closingMenu!=null||drawer.busy()||gridScroll.busy()||tilePress.busy()||focused!=null&&focused.busy()){
                    handler.postDelayed(this,120);return;
                }
                while(artworkCursor<artworkWarmOrder.size()){
                    Tile tile=artworkWarmOrder.get(artworkCursor++);
                    if(tile.isEmpty()||tile.retired||tile.image!=null&&tile.preparationAttempted)continue;
                    Bitmap bitmap=null;
                    try{bitmap=prepareTileBitmap(tile);}
                    catch(Throwable e){Log.e(TAG,"Artwork failed for "+tile.id,e);}
                    if(bitmap!=null){
                        Bitmap source=bitmap,previous=tile.image;
                        Drawable original=tile.artwork;long revision=tile.packageRevision;String label=tile.label;
                        artworkWorkPending=true;
                        maintenanceWorker.execute(()->{
                            Bitmap result=null;
                            try{result=maskArtwork(source);}
                            catch(RuntimeException|OutOfMemoryError error){Log.w(TAG,"Artwork mask failed: "+tile.id,error);}
                            finally{source.recycle();}
                            Bitmap ready=result;
                            handler.post(()->{
                                artworkWorkPending=false;
                                if(isDestroyed()||tile.retired||catalog.lookup(tile.id)!=tile||tile.packageRevision!=revision
                                    ||tile.artwork!=original||tile.image!=previous||!tile.label.equals(label)){
                                    if(ready!=null)ready.recycle();
                                }else if(ready!=null){
                                    tile.image=ready;tile.preparationAttempted=true;tile.artwork=null;
                                    if(tile==returningTile&&returnWaiting)captureMorphOrigin(tile);
                                    if(nativeTiles)invalidate();else invalidateScene();
                                }
                                if(resumed&&artworkWarmScheduled)postOnAnimation(this);
                            });
                        });
                        return;
                    }
                    // Prepare one resource per vsync to avoid blocking the renderer.
                    postOnAnimation(this);
                    return;
                }
                artworkWarmScheduled=false;
                maintenanceWorker.execute(artworkMasker::clear);
            }
        };
        void scheduleArtworkWarmup(){
            rebuildArtworkWarmOrder();
            artworkCursor=0;
            artworkWarmScheduled=true;
            removeCallbacks(artworkStep);
            postOnAnimation(artworkStep);
            Log.i(TAG,"artwork.queue count="+artworkWarmOrder.size());
        }
        /** One preallocated material gradient drawn through the same squircle path.
         * The glow has no independent border or additional alpha-masked bitmap; it
         * makes the *focused surface* gently respond to navigation direction.
         */
        private void drawInstallProgress(Canvas c,Tile tile,float x,float y,float w,float h){
            float reveal=UiGeometry.clamp(tile.installReveal.value,0f,1f);
            if(reveal<.001f||tile.retired)return;
            paint.reset();paint.setAntiAlias(true);paint.setColor(((int)(85*reveal))<<24);
            drawSquircle(c,x,y,w,h,UiGeometry.TILE_RADIUS*w/252f,paint);
            float cx=x+w/2f,cy=y+h/2f,r=25f*w/252f*(.7f+.3f*reveal);
            paint.setColor(((int)(179*reveal))<<24);c.drawCircle(cx,cy,r,paint);
            paint.setColor(((int)(238*reveal)<<24)|0xffffff);c.drawArc(cx-r,cy-r,cx+r,cy+r,-90f,360f*UiGeometry.clamp(tile.installSweep.value,0f,1f),true,paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(2f*w/252f);paint.setColor(((int)(221*reveal)<<24)|0xffffff);c.drawCircle(cx,cy,r,paint);paint.setStyle(Paint.Style.FILL);
        }
        private final ArtworkMasker artworkMasker=new ArtworkMasker();
        private Bitmap maskArtwork(Bitmap source){
            return artworkMasker.mask(source);
        }
        private final android.graphics.ColorFilter[] focusTints=createFocusTints();
        private android.graphics.ColorFilter[] createFocusTints(){
            android.graphics.ColorFilter[] result=new android.graphics.ColorFilter[65];
            for(int i=0;i<result.length;i++){
                float f=.96f+.04f*i/(result.length-1);
                result[i]=new ColorMatrixColorFilter(new float[]{f,0,0,0,0, 0,f,0,0,0, 0,0,f,0,0, 0,0,0,1,0});
            }
            return result;
        }
        private void drawTile(Canvas c,Tile tile,float cx,float cy,float focused,float pressed,boolean dockContext){
            float z=UiGeometry.clamp(focused,0f,1.025f);
            float w=UiGeometry.TILE_IDLE_WIDTH+(UiGeometry.TILE_MAX_WIDTH-UiGeometry.TILE_IDLE_WIDTH)*z;
            float h=UiGeometry.TILE_IDLE_HEIGHT+(UiGeometry.TILE_MAX_HEIGHT-UiGeometry.TILE_IDLE_HEIGHT)*z;
            // Focus has two readable phases: quick engagement followed by a soft physical settle.
            // A slight lift makes the transition visible without using a heavy shadow.
            float lift=0f;
            float compression=1f-MotionProfile.PRESS_DEPTH*UiGeometry.clamp(pressed,0,1f);
            // Scaling and edit feedback remain centered in the same layout cell.
            // Scale the entire layer around its center, not only its background.
            // Icons, HDMI labels and squircle share exactly the same press transform.
            int wholeTile=c.save();
            c.rotate(tile.tilt.value+tile.ring.value,cx,cy);
            float visible=UiGeometry.clamp(tile.presence.value,0f,1f);
            float editScale=tile.retired?visible:.94f+.06f*visible;
            c.scale(compression*editScale*(1f+UiGeometry.FOCUS_GAIN*z),compression*editScale*(1f+UiGeometry.FOCUS_GAIN*z),cx,cy);
            float x=cx-w/2f,y=cy-h/2f;
            // No shadow bitmap, nested offscreen layers, CLEAR or DST_IN: these were
            // causing high render-thread cost and aliasing during move animation.
            if(tile.image!=null && !tile.image.isRecycled()){
                paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);
                paint.setAlpha(Math.round(255*visible));
                paint.setColorFilter(focusTints[Math.round(UiGeometry.clamp(z,0f,1f)*64)]);
                bounds.set(x-w/252f,y-h/142f,x+w+w/252f,y+h+h/142f);
                c.drawBitmap(tile.image,null,bounds,paint);
                paint.setColorFilter(null);
                c.restoreToCount(wholeTile);
                return;
            }
            if(tile.packageName!=null){
                // A slow/invalid vendor banner must never display as an empty color tile.
                material(c,x,y,w,h,Math.min(UiGeometry.TILE_RADIUS,Math.min(w,h)*.42f),1);
                drawFittedText(c,tile.label,cx,cy+9,27,fg(),w-34);

                c.restoreToCount(wholeTile);
                return;
            }
            drawShortcut(c,tile,cx,cy,x,y,w,h);

            c.restoreToCount(wholeTile);
        }
        private void drawShortcut(Canvas c,Tile tile,float cx,float cy,float x,float y,float w,float h){
            int slot=catalog.dock.indexOf(tile);float sampleX=slot<0?0:UiGeometry.centerX(slot)-126;
            float sampleY=slot<0?0:docTop()+UiGeometry.DOCK_HEIGHT/2f-71;
            if(slot<0&&tile.exiting){sampleX=tile.exitX-126f;sampleY=tile.exitY-71f;}
            materialAt(c,x,y,w,h,UiGeometry.TILE_RADIUS,1,sampleX,sampleY);
            if(tile.isEmpty()){
                drawSolar(c,"plus",cx,cy,48,fg());
            }
        }
        private void drawGrid(Canvas c,float progress){
            if(nativeTiles)return;
            // Grid is attached to Dock's lower edge throughout the *same* slide trajectory.
            
            float clipTop=gridClipTop();
            float clipBottom=UiGeometry.gridClipBottom(progress);
            if(clipTop>=clipBottom)return;
            int saved=c.save();c.clipRect(0,clipTop,UiGeometry.WIDTH,clipBottom);
            int count=catalog.grid.size();
            if(count==0 && progress>0.9f)text(c,"Chưa có ứng dụng",960,550,32,fg(),false,Paint.Align.CENTER);
            int totalRows=(count+5)/6;
            for(int rowIndex=0;rowIndex<totalRows;rowIndex++){
                float top=UiGeometry.rowTop(rowIndex,gridScroll.value)+rowOffset(rowIndex);
                if(top+UiGeometry.TILE_MAX_HEIGHT+42<clipTop || top>clipBottom)continue;
                for(int col=0;col<6;col++){
                    int index=rowIndex*6+col;if(index>=count)break;
                    Tile item=catalog.grid.get(index);
                    boolean focused=page==1&&!focusDrawerDock&&index==gridFocus;
                    float center=UiGeometry.centerX(col);
                    float cx=center+item.offsetX.value;
                    float cy=top+UiGeometry.TILE_MAX_HEIGHT/2f+item.offsetY.value;
                    if(item.traveling)continue;
                    drawTile(c,item,cx,cy,item.scale.value,focused?tilePress.value:0,false);
                    if(item.labelAlpha.value>.005f || (moveMode&&!moveDock&&index==gridFocus)){
                        float labelOpacity=item.labelAlpha.value;
                        float labelProgress=UiGeometry.clamp(labelOpacity,0f,1f);
                        textOpacity=labelProgress;
                        // tvOS-like reveal: the title begins slightly ABOVE its resting
                        // baseline and descends into place while fading in.
                        drawFittedText(c,item.label,center,
                            top+UiGeometry.LABEL_BASELINE+MotionProfile.LABEL_START_Y*(1f-labelProgress),
                            UiGeometry.APP_LABEL_SIZE,fg(),239f);
                        textOpacity=1f;
                    }
                }
            }
            c.restoreToCount(saved);
        }
        private void drawFittedText(Canvas c,String content,float x,float y,float size,int color,float maxWidth){
            text(c,fittedText(content,size,true,maxWidth),x,y,size,color,true,Paint.Align.CENTER);
        }
        private String truncate(String s,int max){return s.length()>max?s.substring(0,max-1)+"…":s;}
        void invalidatePreviewCache(){
            if(previewCache!=null){previewCache.recycle();previewCache=null;}
        }
        private void drawSettingsText(Canvas c,String value,float x,float y,float size,int color,boolean bold,float maxWidth){
            text(c,fittedText(value,size,bold,maxWidth),x,y,size,color,bold,Paint.Align.LEFT);
        }
        private void enterDrawer(boolean firstApplication){
            page=1;focusHeader=false;focusDrawerDock=false;
            if(catalog.grid.isEmpty()){drawer.aim(1f,MotionProfile.DRAWER_OPEN_K,MotionProfile.DRAWER_OPEN_D);invalidate();return;}
            // Home Down explicitly chooses the first application; internal callers
            // may retain a source-column entry when needed.
            gridFocus=firstApplication?0:UiGeometry.belowDock(dockFocus,0,catalog.grid.size());
            gridFirstRow=0;gridScroll.aim(0f);drawer.aim(1f,MotionProfile.DRAWER_OPEN_K,MotionProfile.DRAWER_OPEN_D);invalidate();
        }
        private void requestApps(){
            if(airPlayDisplayVisible)return;
            cancelHeldInput();closeMenu();stopMove();replaceSlot=-1;
            if(dialogAction!=null)dismissDialog();
            if(launchingTile!=null&&!launchDispatched)resetLaunchMotion();
            if(!resumed||!hasWindowFocus()){
                appsNeedsHome=true;
                exitDrawer();
                settleDrawerPage();
            }
            appsRequested=true;invalidate();
        }
        private void openRequestedApps(){
            if(!appsRequested||!resumed||!hasWindowFocus()||!startupStarted
                    ||startupReveal.busy()||launchingTile!=null||returningTile!=null)return;
            if(appsNeedsHome&&android.os.SystemClock.uptimeMillis()<returnVisibleAt){
                postInvalidateOnAnimation();return;
            }
            appsRequested=false;appsNeedsHome=false;
            if(page==0){enterDrawer(true);updateFocus();}
        }
        private void showHomeFromSystem(){
            if(airPlayDisplayVisible)leaveAirPlayDisplay();
            appsRequested=false;appsNeedsHome=false;
            cancelHeldInput();closeMenu();stopMove();
            if(dialogAction!=null)dismissDialog();
            if(returningTile!=null||leftForExternalApp||(pendingReturnFeedback()&&returnFeedback.contains("origin_id"))){updateFocus();return;}
            focusHeader=false;exitDrawer();updateFocus();
        }
        private void exitDrawer(){page=0;focusDrawerDock=false;replaceSlot=-1;
            drawer.aim(0f,MotionProfile.DRAWER_CLOSE_K,MotionProfile.DRAWER_CLOSE_D);invalidate();}
        private void updateFocus(){
            if(focusHeader&&page==0)headerFocusAnim.aim(1f,MotionProfile.HEADER_IN_K,MotionProfile.HEADER_IN_D);
            else headerFocusAnim.aim(0f,MotionProfile.HEADER_OUT_K,MotionProfile.HEADER_OUT_D);
            invalidate();
        }
        private void back(){
            if(menu!=null){
                boolean returnToInputs=menu.isAirPlayModeMenu;
                cancelHeldInput();closeMenu();
                if(returnToInputs)openInputMenu(true);
                return;
            }
            if(moveMode){stopMove();return;}
            if(page==1){exitDrawer();return;}
            if(focusHeader){cancelHeldInput();focusHeader=false;updateFocus();return;}
            // Stay on Home. Never unexpectedly open Sony settings or disable stock launcher.
        }
        private void shortPress(){
            if(menu!=null){if(menu.selected<0)activateHeader();else selectMenuItem();return;}
            if(moveMode){stopMove();return;}
            if(page==0){if(focusHeader)activateHeader();
                else if(!catalog.dock.isEmpty())open(catalog.dock.get(dockFocus));return;}
            if(focusDrawerDock){open(catalog.dock.get(dockFocus));return;}
            if(catalog.grid.isEmpty())return;
            Tile tile=catalog.grid.get(gridFocus);
            if(replaceSlot>=0){
                int to=replaceSlot;replaceSlot=-1;
                animateCatalogChange(()->catalog.replaceAt(to,tile));
                dockFocus=Math.max(0,catalog.dock.indexOf(tile));focusDrawerDock=true;
                return;
            }
            open(tile);
        }
        private void navigationCue(int code){
            if(code==KeyEvent.KEYCODE_DPAD_LEFT)focusDepth.navigate(-1,0);
            else if(code==KeyEvent.KEYCODE_DPAD_RIGHT)focusDepth.navigate(1,0);
            else if(code==KeyEvent.KEYCODE_DPAD_UP)focusDepth.navigate(0,-1);
            else if(code==KeyEvent.KEYCODE_DPAD_DOWN)focusDepth.navigate(0,1);
        }
        // Bounded elasticity belongs only to the focused floating surface. Repeats maintain force,
        // hold a bounded force; progressive stiffness resists extension near the limit.
        private final ElasticBoundary edgeElastic=new ElasticBoundary();
        private final ElasticBoundary.Axis edgeX=edgeElastic.x,edgeY=edgeElastic.y;
        private int edgeKey,edgeRegion,lastEdgeRegion,edgeHeader;
        private float edgeAnchorX=1f,edgeAnchorY=1f;
        private final ElasticBoundary.Approach edgeApproach=new ElasticBoundary.Approach();
        private boolean edgeWasMoving;
        private Tile edgeTile;
        private boolean edgeDeformed(){return edgeX.busy()||edgeY.busy()||Math.abs(edgeX.value)>.00001f||Math.abs(edgeY.value)>.00001f;}
        private float stretchScaleX(float strength){return 1f+strength*edgeX.value*edgeAnchorX;}
        private float stretchScaleY(float strength){return 1f+strength*edgeY.value*edgeAnchorY;}
        private void stretchEdge(Canvas c,RectF r,float strength){
            c.scale(stretchScaleX(strength),stretchScaleY(strength),
                edgeAnchorX<0?r.right:r.left,edgeAnchorY<0?r.bottom:r.top);
        }
        private void clearEdgeOnContextSwitch(){
            if(edgeDeformed()){
                if(edgeRegion==1||lastEdgeRegion==1)invalidateScene();
                if((edgeRegion==2||lastEdgeRegion==2)&&headerNode!=null)headerNode.invalidate();
            }
            edgeKey=0;edgeX.aim(0f);edgeX.value=0f;edgeX.velocity=0f;
            edgeY.aim(0f);edgeY.value=0f;edgeY.velocity=0f;edgeWasMoving=false;
        }
        private void stretchHeaderPill(Canvas c,float left,float width,boolean selected){
            int save=c.save();
            glassMaterials.setLiveRims(edgeRegion==2 && selected && edgeDeformed());
            if(edgeRegion==2 && selected)stretchEdge(c,new RectF(left,HEADER_TOP,left+width,HEADER_TOP+HEADER_HEIGHT),.025f);
            glassMaterials.drawPillShadow(c,left,HEADER_TOP,width,HEADER_HEIGHT);
            material(c,left,HEADER_TOP,width,HEADER_HEIGHT,HEADER_HEIGHT/2f,2);
            glassMaterials.setLiveRims(false);c.restoreToCount(save);
        }
        private Tile focusedTileForEdge(){
            boolean dock=moveMode?moveDock:page==0||focusDrawerDock;
            ArrayList<Tile> items=dock?catalog.dock:catalog.grid;
            int index=dock?dockFocus:gridFocus;
            return index>=0&&index<items.size()?items.get(index):null;
        }
        private String navigationState(){
            return page+":"+focusHeader+":"+headerSelection+":"+dockFocus+":"+gridFocus
                +":"+focusDrawerDock+":"+moveDock+":"+(menu==null?-2:menu.selected)+":"+dialogConfirm;
        }
        private String focusSoundTarget(){
            if(dialogAction!=null)return "dialog:"+dialogConfirm;
            if(menu!=null&&menu.selected>=0)return "menu:"+System.identityHashCode(menu)+":"+menu.selected;
            if(closingMenu!=null||dialogReveal.value>.001f)return null;
            if(page==0&&focusHeader)return headerSelection==0||headerSelection==2||headerSelection==3?"pill:"+headerSelection:null;
            Tile tile=focusedTileForEdge();return tile!=null?tile.id:null;
        }
        private void playFocusChange(String previous){
            String next=focusSoundTarget();
            if(next!=null&&!next.equals(previous)&&uiSounds!=null){
                if(next.startsWith("menu:")||next.startsWith("dialog:"))uiSounds.navigateMenu();else uiSounds.navigate();
            }
        }
        private boolean directionKey(int code){
            return code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_DPAD_RIGHT
                ||code==KeyEvent.KEYCODE_DPAD_UP||code==KeyEvent.KEYCODE_DPAD_DOWN;
        }
        private void releaseEdge(){edgeKey=0;edgeX.aim(0f);edgeY.aim(0f);invalidate();}
        @Override public boolean onKeyDown(int code,KeyEvent event){
            if(launchingTile!=null){
                if(code==KeyEvent.KEYCODE_BACK&&!launchDispatched){pendingLaunch=null;launchReveal.aim(0f);invalidate();}
                return true;
            }
            if(!directionKey(code))return handleKeyDown(code,event);
            String before=navigationState(),beforeSound=focusSoundTarget();
            boolean handled=handleKeyDown(code,event);
            if(before.equals(navigationState())){
                int nextRegion=dialogAction!=null?4:menu!=null&&menu.selected>=0?3:focusHeader&&page==0?2:1;
                if(nextRegion!=edgeRegion)clearEdgeOnContextSwitch();
                lastEdgeRegion=edgeRegion;edgeRegion=nextRegion;
                edgeKey=code;
                edgeHeader=headerSelection;
                edgeTile=edgeRegion==1?focusedTileForEdge():null;
                float dx=code==KeyEvent.KEYCODE_DPAD_LEFT?-1f:code==KeyEvent.KEYCODE_DPAD_RIGHT?1f:0f;
                float dy=code==KeyEvent.KEYCODE_DPAD_UP?-1f:code==KeyEvent.KEYCODE_DPAD_DOWN?1f:0f;
                if(dx!=0f){if(dx!=edgeAnchorX){edgeX.value=0f;edgeX.velocity=0f;}edgeAnchorX=dx;}
                if(dy!=0f){if(dy!=edgeAnchorY){edgeY.value=0f;edgeY.velocity=0f;}edgeAnchorY=dy;}
                float incoming=edgeApproach.speed(code,event.getEventTime());
                edgeX.press(dx,incoming);edgeY.press(dy,incoming);
                invalidate();
            }else{edgeApproach.moved(code,event.getEventTime());releaseEdge();playFocusChange(beforeSound);}
            return handled;
        }
        private boolean handleKeyDown(int code,KeyEvent event){
            if(dialogAction!=null){
                if(code==KeyEvent.KEYCODE_BACK){dismissDialog();return true;}
                if(code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_DPAD_RIGHT){
                    dialogConfirm=code==KeyEvent.KEYCODE_DPAD_RIGHT&&!dialogButton.isEmpty();invalidate();return true;
                }
                if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER||code==KeyEvent.KEYCODE_NUMPAD_ENTER){if(event.getRepeatCount()==0){holdingOK=true;pressStartedInDialog=true;dialogPressedIndex=dialogConfirm?1:0;press.aim(1f,MotionProfile.PRESS_IN_K,MotionProfile.PRESS_IN_D);}invalidate();return true;}
                return true;
            }
            if(moveMode){
                if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER){holdingOK=true;pressStartedInMenu=false;return true;}
                if(code==KeyEvent.KEYCODE_BACK){stopMove();return true;}
                if(handleMoveKey(code)){invalidate();return true;}
                return true;
            }
            if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER||code==KeyEvent.KEYCODE_NUMPAD_ENTER){
                if(event.getRepeatCount()>0){
                    if(holdingOK&&!longPressed&&canHoldHeaderOrTile()){
                        handler.removeCallbacks(holdAction);
                        holdAction.run();
                    }
                    return true;
                }
                if(!holdingOK){
                    holdingOK=true;longPressed=false;
                    pressStartedInMenu=menu!=null&&menu.selected>=0&&menu.rowEnabled(menu.selected);
                    if(pressStartedInMenu)menu.pressedRow=menu.selected;
                    press.aim(1f,MotionProfile.PRESS_IN_K,MotionProfile.PRESS_IN_D);
                    if(canHoldHeaderOrTile())handler.postDelayed(holdAction,440);
                    invalidate();
                }
                return true;
            }
            if(code==KeyEvent.KEYCODE_BACK){back();return true;}
            if(code==KeyEvent.KEYCODE_MENU){if(menu==null)openTileMenu();else closeMenu();return true;}
            if(menu!=null){
                if(menu.sourceHeader>=0&&(code==KeyEvent.KEYCODE_DPAD_LEFT||code==KeyEvent.KEYCODE_DPAD_RIGHT)){
                    moveHeader(code==KeyEvent.KEYCODE_DPAD_LEFT?-1:1);return true;
                }
                if(code==KeyEvent.KEYCODE_DPAD_UP){moveMenuRow(-1);return true;}
                if(code==KeyEvent.KEYCODE_DPAD_DOWN){moveMenuRow(1);return true;}
                return true;
            }
            if(page==0){
                if(!focusHeader)navigationCue(code);
                if(code==KeyEvent.KEYCODE_DPAD_UP){focusHeader=true;updateFocus();return true;}
                if(code==KeyEvent.KEYCODE_DPAD_DOWN){if(focusHeader){focusHeader=false;updateFocus();}
                    else enterDrawer(true);return true;}
                if(code==KeyEvent.KEYCODE_DPAD_LEFT){if(focusHeader){moveHeader(-1);}
                    else dockFocus=Math.max(0,dockFocus-1);invalidate();return true;}
                if(code==KeyEvent.KEYCODE_DPAD_RIGHT){if(focusHeader){moveHeader(1);}
                    else dockFocus=Math.min(5,dockFocus+1);
                    invalidate();return true;}
                return true;
            }
            if(page==1 && menu==null && !moveMode){
                navigationCue(code);
                if(focusDrawerDock){
                    if(code==KeyEvent.KEYCODE_DPAD_UP){exitDrawer();return true;}
                    if(code==KeyEvent.KEYCODE_DPAD_DOWN){
                        int below=UiGeometry.belowDock(dockFocus,gridFirstRow,catalog.grid.size());
                        if(below>=0){gridFocus=below;focusDrawerDock=false;gridScroll.aim(gridFirstRow);}
                        invalidate();return true;
                    }
                    if(code==KeyEvent.KEYCODE_DPAD_LEFT)dockFocus=Math.max(0,dockFocus-1);
                    if(code==KeyEvent.KEYCODE_DPAD_RIGHT){
                        if(dockFocus<5)dockFocus++;
                        else if(!catalog.grid.isEmpty()){
                            gridFocus=Math.min(gridFirstRow*6,catalog.grid.size()-1);
                            focusDrawerDock=false;gridScroll.aim(gridFirstRow);
                        }
                    }
                    invalidate();return true;
                }
                if(catalog.grid.isEmpty()){if(code==KeyEvent.KEYCODE_DPAD_UP){focusDrawerDock=true;invalidate();}return true;}
                int next=gridFocus;
                if(code==KeyEvent.KEYCODE_DPAD_LEFT){
                    if(next>0)next--;
                    else{focusDrawerDock=true;dockFocus=5;invalidate();return true;}
                }
                if(code==KeyEvent.KEYCODE_DPAD_RIGHT && next+1<catalog.grid.size())next++;
                if(code==KeyEvent.KEYCODE_DPAD_DOWN && next/6<(catalog.grid.size()-1)/6)next=Math.min(catalog.grid.size()-1,next+6);
                if(code==KeyEvent.KEYCODE_DPAD_UP){
                    if(gridFocus<6){focusDrawerDock=true;dockFocus=gridFocus;invalidate();return true;}
                    next=Math.max(0,next-6);
                }
                gridFocus=next;
                int rowIndex=next/6;
                if(rowIndex<gridFirstRow)gridFirstRow=rowIndex;
                if(rowIndex>=gridFirstRow+UiGeometry.VISIBLE_ROWS)gridFirstRow=rowIndex-UiGeometry.VISIBLE_ROWS+1;
                gridScroll.aim(gridFirstRow);invalidate();return true;
            }
            return super.onKeyDown(code,event);
        }
        @Override public boolean onKeyUp(int code,KeyEvent event){
            if(code==edgeKey){releaseEdge();return true;}
            if(code==KeyEvent.KEYCODE_DPAD_CENTER||code==KeyEvent.KEYCODE_ENTER||code==KeyEvent.KEYCODE_NUMPAD_ENTER){
                if(dialogAction!=null){
                    if(!holdingOK)return true; // A dialog opened by this hold waits for a new press.
                    if(uiSounds!=null)uiSounds.press();
                    boolean fire=dialogConfirm&&dialogPressedIndex==1;Runnable action=dialogAction;
                    holdingOK=false;handler.removeCallbacks(holdAction);dismissDialog();if(fire)action.run();return true;
                }
                if(moveMode){holdingOK=false;press.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);stopMove();return true;}
                if(holdingOK){
                    holdingOK=false;handler.removeCallbacks(holdAction);press.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);
                    if(pressStartedInMenu){if(menu!=null&&!longPressed)selectMenuItem();}
                    else if(!longPressed&&(menu==null||menu.selected<0))shortPress();
                    pressStartedInMenu=false;
                    longPressed=false;invalidate();
                }
                return true;
            }
            return super.onKeyUp(code,event);
        }
        private static final class Item {
            boolean toggle,trailing,destructive,keepOpen;Tile iconTile;Bitmap accessoryLabel;
            final String title;String suffix;final Runnable perform;final int wifiId;final boolean connectedWifi;
            Item(String title,String suffix,Runnable perform){this(title,suffix,perform,-1,false);}
            Item(String title,String suffix,Runnable perform,int wifiId,boolean connectedWifi){this.title=title;this.suffix=suffix;this.perform=perform;this.wifiId=wifiId;this.connectedWifi=connectedWifi;}
        }
        private final class Menu {
            String description="";Bitmap descriptionLabel;
            float headerHeight(){return MENU_HEADER+(description.isEmpty()?0f:36f);}
            String title,suffix="";final ArrayList<Item> items=new ArrayList<>();int selected=0;
            float left,top;
            boolean nearTile,featureAnchor;
            int sourceHeader=-1;
            boolean isAirPlayModeMenu;
            boolean radioEnabled=true;
            final SpringValue switchState=new SpringValue(0f,320f,28f),separator=new SpringValue(0f,380f,32f);
            final SpringValue scroll=new SpringValue(0f,440f,39f);
            final SpringValue wifiHeight=new SpringValue(0f,360f,37f),wifiListMix=new SpringValue(1f,380f,34f);
            final SpringValue wifiBusy=new SpringValue(0f,420f,38f);
            boolean radioMenu(){return isAirPlayModeMenu||sourceHeader==0;}
            boolean rowEnabled(int row){
                if(sourceHeader==0&&controls.wifiTogglePending)return row==items.size()-1;
                return !radioMenu()||radioEnabled||row==0||(sourceHeader==0&&row==items.size()-1);
            }
            java.util.List<TvControls.NearbyWifi> wifiNetworks=java.util.Collections.emptyList();
            int visibleRows(){return sourceHeader==0?Math.min(8,items.size()):items.size();}
            float rowOffset(){return UiGeometry.clamp(scroll.value,0f,items.size()-visibleRows());}
            float rowSlot(int row,float offset){
                if(sourceHeader!=0||row<=0)return row;
                return row==items.size()-1?visibleRows()-1:row-offset;
            }
            int checked=-1,previousChecked=-1;
            int pressedRow=-1;
            final SpringValue rowPress=new SpringValue(0f,MotionProfile.PRESS_IN_K,MotionProfile.PRESS_IN_D);
            int connectedWifi=-1,connectingWifi=-1,previousConnectedWifi=-1,previousConnectingWifi=-1;
            final SpringValue statusMix=new SpringValue(1f,380f,32f);
            boolean anchored(){return featureAnchor||nearTile||sourceHeader>=0;}
            Tile sourceTile;
            final MenuMotion.Frame motion=new MenuMotion.Frame();
            Bitmap backdrop;RectF backdropArea;long backdropKey=Long.MIN_VALUE;boolean backdropFine;
            final SpringValue frostMix=new SpringValue(1f,420f,38f);
            Bitmap header;final ArrayList<Bitmap> labels=new ArrayList<>();
            Menu(String title,float anchorX,float anchorY){this.title=title;this.left=anchorX;this.top=anchorY;}
            void add(String title,Runnable action){add(title,"",action);}
            void add(String title,String suffix,Runnable action){items.add(new Item(title,suffix,action));}
        }
        private void choosePinSlot(){
            replaceSlot=dockFocus;enterDrawer(false);gridFocus=0;showToast("Chọn ứng dụng để ghim vào Dock");
        }
        private HashMap<String,float[]> allPositions(){
            HashMap<String,float[]> result=visualPositions(true);result.putAll(visualPositions(false));return result;
        }
        private void applyInstallStates(){
            boolean add=false,refresh=false;
            for(Tile tile:catalog.all){
                InstallTracker.State state=tile.packageName==null?null:installStates.get(tile.packageName);
                if(state==null){
                    if(tile.installPlaceholder&&tile.installSessionId>=0)refresh=true;
                    tile.installSessionId=-1;tile.installProgress=0f;
                    if(!tile.installCompleting)tile.installReveal.aim(0f);
                }else if(!tile.retired){
                    if(tile.installSessionId!=state.sessionId){tile.installCompleting=false;tile.installSweep.velocity=0f;tile.installSweep.value=0f;}
                    tile.installSessionId=state.sessionId;tile.installProgress=state.progress;
                    if(!tile.installCompleting)tile.installSweep.aim(state.progress);
                    tile.installReveal.aim(1f);
                }
            }
            for(InstallTracker.State state:installStates.values()){
                if(getPackageName().equals(state.packageName))continue;
                Tile tile=catalog.lookup("app:"+state.packageName);
                if((tile==null||tile.retired)&&state.label!=null&&!state.label.trim().isEmpty()){
                    try{
                        getPackageManager().getApplicationInfo(state.packageName,0);
                        if(getPackageManager().getLeanbackLaunchIntentForPackage(state.packageName)==null)continue;
                    }catch(android.content.pm.PackageManager.NameNotFoundException installingNewPackage){}
                    tile=catalog.addInstallPlaceholder(state.packageName,state.label,state.icon);
                    tile.installSessionId=state.sessionId;tile.installProgress=state.progress;tile.installSweep.aim(state.progress);tile.installReveal.aim(1f);add=true;
                }
            }
            if(refresh)refreshPackages(true);
            if(add)scheduleArtworkWarmup();invalidate();
        }
        private void refreshPackages(boolean force){
            packageRefreshAgain|=force;
            if(packageRefreshing||isDestroyed())return;
            long now=android.os.SystemClock.uptimeMillis();
            if(!packageRefreshAgain&&now-lastPackageScan<30_000)return;
            lastPackageScan=now;packageScanCount++;
            packageRefreshing=true;
            java.util.function.Supplier<Runnable> scan=catalog.prepareRefresh(packageRefreshAgain);
            packageRefreshAgain=false;
            maintenanceWorker.execute(()->{
                Runnable prepared=null;boolean failed=false;
                try{prepared=scan.get();}catch(RuntimeException error){failed=true;Log.w(TAG,"Catalog scan failed",error);}
                final Runnable refresh=prepared;final boolean scanFailed=failed;
                handler.post(()->{
                    packageRefreshing=false;
                    if(scanFailed)lastPackageScan=0;
                    if(isDestroyed())return;
                    if(!resumed){packageDirty=true;return;}
                    if(packageRefreshAgain){refreshPackages(true);return;}
                    if(refresh!=null){animateCatalogChange(refresh);scheduleArtworkWarmup();applyInstallStates();}
                });
            });
        }
        private boolean packageRefreshing,packageRefreshAgain;
        private long lastPackageScan=android.os.SystemClock.uptimeMillis();
        private int packageScanCount;
        private void animateCatalogChange(Runnable change){
            HashMap<String,float[]> before=allPositions();
            change.run();
            gridFocus=Math.max(0,Math.min(gridFocus,catalog.grid.size()-1));
            gridFirstRow=Math.min(gridFirstRow,Math.max(0,(catalog.grid.size()+5)/6-UiGeometry.VISIBLE_ROWS));
            gridScroll.aim(gridFirstRow);
            HashMap<String,float[]> after=allPositions();
            for(java.util.Map.Entry<String,float[]> entry:before.entrySet()){
                if(after.containsKey(entry.getKey()))continue;
                Tile tile=catalog.lookup(entry.getKey());if(tile==null)continue;
                float[] position=entry.getValue();tile.exiting=true;tile.exitX=position[0];tile.exitY=position[1];tile.exitDock=position[2]>0f;
                tile.presence.aim(0f);
            }
            reflow(true,before);reflow(false,before);invalidateScene();
        }
        private Menu featureMenu(String title){
            RectF origin=headerRect(3);Menu m=new Menu(title,origin.centerX(),origin.centerY());m.featureAnchor=true;return m;
        }
        private void openLauncherSettings(){
            Menu m=featureMenu("Cài đặt pdmvOS");
            m.add("Âm thanh thao tác","",()->{
                prefs.edit().putBoolean("navigation_sound",!prefs.getBoolean("navigation_sound",true)).apply();
                uiSounds.refreshPreference();if(menu!=null)menu.switchState.aim(prefs.getBoolean("navigation_sound",true)?1f:0f);
            });
            m.items.get(0).toggle=true;settleReturnState(m.switchState,prefs.getBoolean("navigation_sound",true)?1f:0f);
            m.add("Định dạng giờ",prefs.getBoolean("clock_12h",false)?"12 giờ":"24 giờ",()->{
                prefs.edit().putBoolean("clock_12h",!prefs.getBoolean("clock_12h",false)).apply();
                clockFormatter=null;clockTick.run();
                if(menu!=null){Item row=menu.items.get(1);row.suffix=prefs.getBoolean("clock_12h",false)?"12 giờ":"24 giờ";prepareTrailingValue(row);invalidate();}
            });
            m.items.get(1).trailing=true;m.items.get(1).keepOpen=true;
            m.add("Ứng dụng ẩn",()->openHidden(0));
            m.add("Cài đặt Android TV",()->systemSettings());
            m.add("Cập nhật pdmvOS",this::openUpdateDialog);
            showMenu(m);
        }
        private void confirmVisibility(Tile tile,boolean hide){
            showDialog(hide?"Ẩn ứng dụng?":"Hiện ứng dụng?",
                hide?tile.label+" sẽ được ẩn khỏi Dock và danh sách ứng dụng. Bạn có thể hiện lại trong Cài đặt pdmvOS.":"Hiện lại "+tile.label+" trong launcher?",
                hide?"Ẩn ứng dụng":"Hiện ứng dụng",()->{
                    animateCatalogChange(()->catalog.setHidden(tile,hide));
                    if(!hide)openHidden(0);
                });
            destructiveDialog=hide;
        }
        private void confirmUninstall(Tile tile){
            showDialog("Gỡ cài đặt ứng dụng?","Gỡ "+tile.label+" khỏi TV? Android sẽ yêu cầu xác nhận trước khi gỡ cài đặt.",
                "Gỡ cài đặt",()->uninstall(tile));destructiveDialog=true;
        }
        private void openHidden(int offset){
            ArrayList<Tile> hidden=new ArrayList<>();
            for(Tile tile:catalog.all)if(!tile.isEmpty()&&!tile.retired&&catalog.hidden(tile))hidden.add(tile);
            Menu m=featureMenu("Ứng dụng ẩn");m.description="Nhấn để bỏ ẩn ứng dụng";
            if(hidden.isEmpty())m.add("Chưa có ứng dụng bị ẩn",this::openLauncherSettings);
            for(int i=offset;i<Math.min(offset+5,hidden.size());i++){
                Tile tile=hidden.get(i);m.add(tile.label,()->confirmVisibility(tile,false));m.items.get(m.items.size()-1).iconTile=tile;
            }
            if(offset+5<hidden.size())m.add("Trang tiếp",()->openHidden(offset+5));
            m.add("Quay lại",this::openLauncherSettings);showMenu(m);
            maintenanceWorker.execute(()->{
                for(Item item:m.items)if(item.iconTile!=null&&item.iconTile.smallIcon==null){
                    Tile tile=item.iconTile;
                    try{
                        android.graphics.drawable.Drawable icon=getPackageManager().getApplicationIcon(tile.packageName);
                        Bitmap bitmap=Bitmap.createBitmap(80,80,Bitmap.Config.ARGB_8888);
                        icon.setBounds(0,0,80,80);icon.draw(new Canvas(bitmap));
                        Bitmap rounded=Bitmap.createBitmap(80,80,Bitmap.Config.ARGB_8888);
                        Paint iconMask=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
                        iconMask.setShader(new android.graphics.BitmapShader(bitmap,android.graphics.Shader.TileMode.CLAMP,android.graphics.Shader.TileMode.CLAMP));
                        new Canvas(rounded).drawRoundRect(0,0,80,80,16,16,iconMask);
                        bitmap.recycle();rounded.prepareToDraw();tile.smallIcon=rounded;
                    }catch(Exception unavailable){Log.w(TAG,"Small app icon unavailable",unavailable);}
                }
                handler.post(()->{if(menu==m)invalidate();});
            });
        }
        private void openTileMenu(){
            boolean dockMode=page==0||focusDrawerDock;
            Tile tile;
            if(dockMode){if(catalog.dock.isEmpty())return;tile=catalog.dock.get(dockFocus);}
            else{if(catalog.grid.isEmpty())return;tile=catalog.grid.get(gridFocus);}
            if(tile.installPlaceholder){showToast("Ứng dụng đang được cài đặt");return;}
            float cx=UiGeometry.centerX(dockMode?dockFocus:gridFocus%6);
            float cy=dockMode?docTop()+UiGeometry.DOCK_HEIGHT/2f:
                UiGeometry.rowTop(gridFocus/6,gridScroll.value)+UiGeometry.TILE_MAX_HEIGHT/2f;
            cy+=dockMode?tile.offsetY.value:rowOffset(gridFocus/6)+tile.offsetY.value;cx+=tile.offsetX.value;
            Menu m=new Menu(tile.label,cx,cy);m.nearTile=true;m.sourceTile=tile;
            if(tile.isEmpty()){
                m.add("Ghim ứng dụng",this::choosePinSlot);
            }else{
                m.add("Mở",()->open(tile));
                m.add("Sắp xếp ứng dụng",()->startMove(dockMode));
                m.add("Ẩn ứng dụng",()->confirmVisibility(tile,true));m.items.get(m.items.size()-1).destructive=true;
                if(dockMode){
                    m.add("Bỏ ghim khỏi Dock",()->animateCatalogChange(()->catalog.unpin(dockFocus)));
                }else{
                    if(catalog.firstEmptySlot()>=0)m.add("Ghim vào Dock",()->animateCatalogChange(()->catalog.pin(tile)));
                }
                if(tile.uninstallable){m.add("Gỡ cài đặt",()->confirmUninstall(tile));m.items.get(m.items.size()-1).destructive=true;}
                if(tile.packageName!=null)m.add("Thông tin ứng dụng",()->appInfo(tile));
            }
            showMenu(m);
        }
        private void closeMenu(){
            if(menu!=null){
                clearEdgeOnContextSwitch();
                closingMenu=menu;menu=null;
                menuReveal.aim(0f,closingMenu.anchored()?MenuMotion.CLOSE_K:MotionProfile.MENU_CLOSE_K,closingMenu.anchored()?MenuMotion.CLOSE_D:MotionProfile.MENU_CLOSE_D);
                menuContent.aim(1f);
            }
            invalidate();
        }
        private void focusMenuRow(int row){
            if(row>=0&&!menu.rowEnabled(row))return;
            if(row>=0){
                int first=(int)menu.scroll.target;
                if(menu.sourceHeader==0&&row>0&&row<menu.items.size()-1){
                    if(row<=first)menu.scroll.aim(row-1);
                    else if(row>first+menu.visibleRows()-2)menu.scroll.aim(row-menu.visibleRows()+2);
                }
                if(menu.sourceHeader==0&&first!=(int)menu.scroll.target)prepareWifiLabels(menu);
                float slot=menu.rowSlot(row,menu.scroll.target);
                if(menu.selected<0)settleReturnState(menuSelection,slot);
                else menuSelection.aim(slot);
            }
            menu.selected=row;invalidate();
        }
        private void moveMenuRow(int direction){
            int first=menu.sourceHeader>=0?-1:0;
            for(int row=menu.selected+direction;row>=first&&row<menu.items.size();row+=direction){
                if(row<0||menu.rowEnabled(row)){focusMenuRow(row);return;}
            }
        }
        private void selectMenuItem(){
            if(menu==null||menu.selected<0||!menu.rowEnabled(menu.selected)||(inputMenuOutgoing!=null&&inputMenuChange.value<.5f))return;
            if(uiSounds!=null)uiSounds.press();
            clearEdgeOnContextSwitch();
            if(menu.pressedRow!=menu.selected||menu.rowPress.value<.35f)menu.rowPress.velocity=Math.max(menu.rowPress.velocity,12f);
            menu.pressedRow=menu.selected;
            menu.rowPress.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);
            Item item=menu.items.get(menu.selected);
            if(item.toggle||item.keepOpen||menu.isAirPlayModeMenu||(menu.sourceHeader==0&&menu.selected<menu.items.size()-1)){
                item.perform.run();invalidate();return;
            }
            closingMenu=menu;menu=null;
            menuReveal.aim(0f,closingMenu.anchored()?MenuMotion.CLOSE_K:MotionProfile.MENU_CLOSE_K,closingMenu.anchored()?MenuMotion.CLOSE_D:MotionProfile.MENU_CLOSE_D);
            menuContent.aim(1f);
            item.perform.run();invalidate();
        }
        private boolean sameMenu(Menu a,Menu b){
            if(a==null||a.sourceTile!=b.sourceTile||a.sourceHeader!=b.sourceHeader||a.nearTile!=b.nearTile||a.featureAnchor!=b.featureAnchor||!a.title.equals(b.title)||!a.description.equals(b.description)||!a.suffix.equals(b.suffix)||a.items.size()!=b.items.size())return false;
            for(int i=0;i<a.items.size();i++){
                Item left=a.items.get(i),right=b.items.get(i);
                if(left.toggle!=right.toggle||left.trailing!=right.trailing||left.iconTile!=right.iconTile||left.destructive!=right.destructive||!left.title.equals(right.title)||!left.suffix.equals(right.suffix)||left.wifiId!=right.wifiId||left.connectedWifi!=right.connectedWifi)return false;
            }
            return true;
        }
        private void showMenu(Menu m){
            clearEdgeOnContextSwitch();
            Menu previous=closingMenu;boolean reversing=sameMenu(previous,m);
            if(previous!=null&&((previous.sourceHeader==2&&m.sourceHeader==2&&previous.isAirPlayModeMenu!=m.isAirPlayModeMenu)||(previous.featureAnchor&&m.featureAnchor&&!reversing))){
                inputMenuOrigin.set(menuPanelRect(previous));
                inputMenuOutgoing=previous;
                settleReturnState(inputMenuChange,0f);
                inputMenuChange.aim(1f);
            }else{
                inputMenuOutgoing=null;
                settleReturnState(inputMenuChange,1f);
            }
            if(reversing){
                if(m.sourceHeader<0)m.selected=Math.min(previous.selected,m.items.size()-1);
                m.header=previous.header;m.descriptionLabel=previous.descriptionLabel;m.labels.addAll(previous.labels);
                for(int i=0;i<m.items.size();i++)m.items.get(i).accessoryLabel=previous.items.get(i).accessoryLabel;
                if(m.sourceHeader==0)prepareWifiLabels(m);
                if(previous.backdrop!=null&&menuRect(previous).equals(menuRect(m))){
                    m.backdrop=previous.backdrop;m.backdropArea=new RectF(previous.backdropArea);m.backdropKey=previous.backdropKey;m.backdropFine=previous.backdropFine;
                }
            }else prepareMenu(m);
            closingMenu=null;menu=m;
            longPressed=holdingOK;pressStartedInMenu=false;settleReturnState(press,0f);
            m.frostMix.value=1;m.frostMix.velocity=0;m.frostMix.aim(1f);
            if(reversing&&m.sourceHeader<0){
                menuSelection.aim(m.selected);
                menuRowEmphasis.aim(m.selected>=0?1f:0f);
            }else{
                settleReturnState(menuSelection,Math.max(0,m.selected));
                settleReturnState(menuRowEmphasis,m.selected>=0?1f:0f);
            }
            settleReturnState(menuContent,1f);
            menuReveal.aim(1f,m.anchored()?MenuMotion.OPEN_K:MotionProfile.MENU_OPEN_K,m.anchored()?MenuMotion.OPEN_D:MotionProfile.MENU_OPEN_D);
            if(m.backdrop==null){RectF area=menuCaptureArea(m);requestMenuBackdrop(m,area,underlyingSceneKey(area),true);}
            invalidate();
        }
        private RectF menuCaptureArea(Menu m){
            RectF region=menuRect(m);
            if(inputMenuOutgoing!=null)region.union(inputMenuOrigin);
            if(m.anchored()){region.union(m.left-150f,m.top-100f,m.left+150f,m.top+100f);region.inset(-24f,-24f);}
            return glassCaptureArea(region);
        }
        private void requestMenuBackdrop(Menu m,RectF area,long key,boolean first){
            if(menuWorkPending||toastWorkerClosed)return;
            Picture picture=recordGlassRegion(area,6,0);menuWorkPending=true;
            materialWorker().execute(()->{
                Bitmap sample=null,result=null;
                try{
                    sample=Bitmap.createBitmap(picture.getWidth(),picture.getHeight(),Bitmap.Config.ARGB_8888);
                    new Canvas(sample).drawPicture(picture);result=WallpaperStore.popupBlur(sample,3);result.prepareToDraw();
                }catch(RuntimeException|OutOfMemoryError error){Log.w(TAG,"Menu backdrop unavailable",error);}
                finally{if(sample!=null)sample.recycle();releaseCapturePicture(picture);}
                Bitmap ready=result;
                if(toastWorkerClosed){if(ready!=null)ready.recycle();return;}
                handler.post(()->{
                    menuWorkPending=false;
                    if(toastWorkerClosed||(m!=menu&&m!=closingMenu)){if(ready!=null)ready.recycle();return;}
                    if(ready!=null){m.backdrop=ready;m.backdropArea=area;m.backdropKey=key;m.backdropFine=true;invalidateOverlay();}
                });
            });
        }
        private void refreshMenuBackdrop(Menu m){
            // The flight crosses the source tile as its press spring releases.
            // Capture that corridor once; re-rasterizing its moving artwork at
            // every VSYNC stalls older TVs. Reuse it throughout the flight even
            // when rapid input reverses the drawer underneath; refresh at rest.
            if(m.anchored()&&m.backdrop!=null&&(menuReveal.busy()||inputMenuOutgoing!=null)){
                glassMaterials.setMenuBackdrop(m.backdrop,m.backdropArea);return;
            }
            RectF area=menuCaptureArea(m);long key=underlyingSceneKey(area);
            if(m.sourceHeader==0&&m.wifiHeight.busy()&&m.backdrop!=null&&m.backdropArea.contains(area)){
                glassMaterials.setMenuBackdrop(m.backdrop,m.backdropArea);return;
            }
            if(m.backdrop==null||!area.equals(m.backdropArea)){
                m.backdrop=captureGlassRegion(area,6,0);m.backdropArea=area;m.backdropKey=key;m.backdropFine=false;
            }
            if(!m.backdropFine||key!=m.backdropKey)requestMenuBackdrop(m,area,key,false);
            glassMaterials.setMenuBackdrop(m.backdrop,m.backdropArea);
        }
        private int withOpacity(int color,float opacity){return (Math.round(Color.alpha(color)*opacity)<<24)|(color&0x00ffffff);}
        private float menuHeight(Menu m){
            return UiGeometry.popupHeight(m.visibleRows())+m.headerHeight()-MENU_HEADER;
        }
        private RectF menuRect(Menu m){
            UiGeometry.menuRect(m.visibleRows(),m.sourceHeader,m.nearTile,m.left,m.top,rectScratch);
            RectF panel=new RectF(rectScratch[0],rectScratch[1],rectScratch[2],rectScratch[3]);
            panel.bottom+=m.headerHeight()-MENU_HEADER;
            if(panel.bottom>UiGeometry.HEIGHT-20f)panel.offset(0,UiGeometry.HEIGHT-20f-panel.bottom);
            return panel;
        }
        private MenuMotion.Frame menuMotion(Menu m,RectF target){
            float x=m.left,y=m.top;
            if(m.sourceHeader>=0){RectF button=headerRect(m.sourceHeader);x=button.centerX();y=button.centerY();}
            TileNode source=m.sourceTile==null?null:tileNodes.get(m.sourceTile.id);
            if(source!=null&&canvasScale>0f){
                x=(source.getX()+source.getPivotX()-canvasLeft)/canvasScale;
                y=(source.getY()+source.getPivotY()-canvasTop)/canvasScale;
            }
            if(m.sourceHeader>=0||m.featureAnchor)MenuMotion.resolveFromScale(menuReveal.value,menuReveal.velocity,x,y,target.centerX(),target.centerY(),Math.min(44f/MENU_WIDTH,44f/target.height()),m.motion);
            else MenuMotion.resolve(menuReveal.value,menuReveal.velocity,x,y,target.centerX(),target.centerY(),target.height(),m.motion);
            return m.motion;
        }
        private RectF menuVisualRect(Menu m){
            RectF r=menuPanelRect(m);
            if(!m.anchored()){
                SurfaceMotion.resolve(SurfaceMotion.MENU,menuReveal.value,menuReveal.velocity,floatingMenuPose);
                float hw=r.width()*floatingMenuPose.scaleX/2f,hh=r.height()*floatingMenuPose.scaleY/2f,cy=r.centerY()+floatingMenuPose.y;
                r.set(r.centerX()-hw,cy-hh,r.centerX()+hw,cy+hh);return r;
            }
            MenuMotion.Frame f=menuMotion(m,r);
            float w=r.width()*f.scaleX/2f,h=r.height()*f.scaleY/2f;
            r.set(f.x-w,f.y-h,f.x+w,f.y+h);return r;
        }
        private RectF menuPanelRect(Menu m){
            RectF r=menuRect(m);
            if(m.sourceHeader==0&&m.wifiHeight.value>0f)
                r.bottom=r.top+UiGeometry.clamp(m.wifiHeight.value,UiGeometry.popupHeight(2),UiGeometry.popupHeight(8));
            if(inputMenuOutgoing!=null){
                float progress=UiGeometry.clamp(inputMenuChange.value,-.04f,1.04f);
                r.top=inputMenuOrigin.top+(r.top-inputMenuOrigin.top)*progress;
                r.bottom=inputMenuOrigin.bottom+(r.bottom-inputMenuOrigin.bottom)*progress;
            }
            return r;
        }
        private final android.util.LruCache<String,Bitmap> menuTextures=new android.util.LruCache<String,Bitmap>(4*1024*1024){
            @Override protected int sizeOf(String key,Bitmap image){return image.getAllocationByteCount();}
            // Eviction only releases cache ownership. A live/closing Menu can
            // still own the same texture, so never recycle it from this cache.
        };
        private final android.util.LruCache<String,Bitmap> textTextures=new android.util.LruCache<String,Bitmap>(2*1024*1024){
            @Override protected int sizeOf(String key,Bitmap image){return image.getAllocationByteCount();}
        };
        private static final float TEXT_RASTER_SCALE=2f;
        private final java.util.WeakHashMap<Bitmap,Integer> textInks=new java.util.WeakHashMap<>();
        private static final String[] COMMON_MENU_LABELS={"Mở","Sắp xếp ứng dụng","Bỏ ghim khỏi Dock","Ghim vào Dock","Gỡ cài đặt","Thông tin ứng dụng","Ghim ứng dụng"};
        private int menuWarmCursor;
        private final Runnable menuWarmup=new Runnable(){
            @Override public void run(){
                int count=COMMON_MENU_LABELS.length+catalog.dock.size();
                if(!resumed||menuWarmCursor>=count)return;
                if(motionWasActive||holdingOK||menu!=null||closingMenu!=null){handler.postDelayed(this,180);return;}
                if(menuWarmCursor<COMMON_MENU_LABELS.length)menuLabel(COMMON_MENU_LABELS[menuWarmCursor],"",POPUP_TEXT_SIZE,false,(int)MENU_ROW,0f);
                else menuLabel(catalog.dock.get(menuWarmCursor-COMMON_MENU_LABELS.length).label,"",POPUP_TITLE_SIZE,true,(int)MENU_HEADER,0f);
                if(++menuWarmCursor<count)postOnAnimation(this);
            }
        };
        private Bitmap textBitmap(int width,int height){
            return textBitmap(width,height,fg());
        }
        private Bitmap textBitmap(int width,int height,int ink){
            Bitmap image=Bitmap.createBitmap(width*2,height*2,Bitmap.Config.ALPHA_8);textInks.put(image,ink);return image;
        }
        private Canvas textCanvas(Bitmap image){Canvas c=new Canvas(image);c.scale(TEXT_RASTER_SCALE,TEXT_RASTER_SCALE);return c;}
        private Bitmap tileLabelBitmap(String label){
            String key="tile-lbl|"+label;
            Bitmap cached=textTextures.get(key);if(cached!=null)return cached;
            Bitmap image=textBitmap(252,36);
            Canvas surface=textCanvas(image);
            textOpacity=1f;
            drawFittedText(surface,label,126f,24f,UiGeometry.APP_LABEL_SIZE,fg(),239f);
            image.prepareToDraw();textTextures.put(key,image);return image;
        }
        private Bitmap toastLabelBitmap(String message,int width,int height,float baseline){
            String key="toast|"+width+"|"+height+"|"+message;
            Bitmap cached=textTextures.get(key);if(cached!=null)return cached;
            Bitmap image=textBitmap(width,height);
            Canvas surface=textCanvas(image);
            textOpacity=1f;
            drawSettingsText(surface,message,0f,baseline,24,fg(),false,width);
            image.prepareToDraw();textTextures.put(key,image);return image;
        }
        private Bitmap dialogContentBitmap(int height){
            ArrayList<String> lines=dialogLines();
            String key="dlg-body|"+height+"|"+dialogTitle+"|"+dialogBody;
            Bitmap cached=textTextures.get(key);if(cached!=null)return cached;
            Bitmap image=textBitmap((int)DIALOG_WIDTH,Math.max(1,height));
            Canvas surface=textCanvas(image);
            textOpacity=1f;
            configureTextPaint(measurePaint,POPUP_TITLE_SIZE,true);
            float textLeft=UiGeometry.POPUP_TITLE_INSET;
            text(surface,dialogTitle,textLeft,UiGeometry.POPUP_TITLE_INSET-measurePaint.ascent(),
                POPUP_TITLE_SIZE,fg(),true,Paint.Align.LEFT);
            float y=DIALOG_BODY_TOP+22;
            for(String line:lines){
                text(surface,line,textLeft,y,POPUP_TEXT_SIZE,fg(),false,Paint.Align.LEFT);
                y+=DIALOG_LINE_HEIGHT;
            }
            image.prepareToDraw();textTextures.put(key,image);return image;
        }
        private Bitmap dialogButtonBitmap(String label,int width,int ink){
            buttonTextDepth++;
            try{return rasterDialogButton(label,width,ink);}finally{buttonTextDepth--;}
        }
        private Bitmap rasterDialogButton(String label,int width,int ink){
            int w=Math.max(1,width);
            String key="dlg-btn|"+w+"|"+ink+"|"+label;
            Bitmap cached=textTextures.get(key);if(cached!=null)return cached;
            Bitmap image=textBitmap(w,(int)UiGeometry.POPUP_ROW_HEIGHT,ink);
            Canvas surface=textCanvas(image);
            textOpacity=1f;
            configureTextPaint(measurePaint,POPUP_TEXT_SIZE,false);
            float baseline=(UiGeometry.POPUP_ROW_HEIGHT-measurePaint.ascent()-measurePaint.descent())/2f;
            text(surface,fittedText(label,POPUP_TEXT_SIZE,false,w-2*UiGeometry.POPUP_TEXT_PADDING),
                w*.5f,baseline,POPUP_TEXT_SIZE,ink,false,Paint.Align.CENTER);
            image.prepareToDraw();textTextures.put(key,image);return image;
        }
        private Bitmap menuLabel(String label,String suffix,float size,boolean bold,int height,float rightPadding){
            return menuLabel(label,suffix,size,bold,height,rightPadding,0f);
        }
        private Bitmap menuLabel(String label,String suffix,float size,boolean bold,int height,float rightPadding,float leftPadding){
            buttonTextDepth++;
            try{return rasterMenuLabel(label,suffix,size,bold,height,rightPadding,leftPadding);}finally{buttonTextDepth--;}
        }
        private Bitmap rasterMenuLabel(String label,String suffix,float size,boolean bold,int height,float rightPadding,float leftPadding){
            String key="clear|"+size+"|"+bold+"|"+height+"|"+label+"|"+suffix+"|"+rightPadding+"|"+leftPadding;
            Bitmap cached=menuTextures.get(key);if(cached!=null)return cached;
            configureTextPaint(measurePaint,size,bold);Paint.FontMetrics fm=measurePaint.getFontMetrics();
            float baseline=bold?UiGeometry.POPUP_TITLE_INSET-fm.ascent:(MENU_ITEM_HEIGHT-fm.ascent-fm.descent)/2f;
            float inset=bold?UiGeometry.POPUP_TITLE_INSET:MENU_PAD+UiGeometry.POPUP_TEXT_PADDING;
            float available=MENU_WIDTH-2*inset-rightPadding-leftPadding;
            inset+=leftPadding;
            // Preserve the logical origin and baseline; omit only unused right/bottom
            // transparency instead of uploading an entire 440x80 row at double density.
            int usedWidth=suffix.isEmpty()?Math.min((int)MENU_WIDTH,(int)Math.ceil(inset+Math.min(available,measurePaint.measureText(normalizedText(label)))+8f)):(int)MENU_WIDTH;
            int usedHeight=Math.min(height,(int)Math.ceil(baseline+fm.bottom+8f));
            Bitmap image=suffix.isEmpty()?textBitmap(Math.max(1,usedWidth),Math.max(1,usedHeight)):
                Bitmap.createBitmap(Math.max(1,usedWidth)*2,Math.max(1,usedHeight)*2,Bitmap.Config.ARGB_8888);
            Canvas c=textCanvas(image);
            if(suffix.isEmpty()){
                drawSettingsText(c,label,inset,baseline,size,fg(),bold,available);
            }else{
                float labelWidth=measurePaint.measureText(label);
                text(c,label,inset,baseline,size,fg(),bold,Paint.Align.LEFT);
                float suffixOffset=labelWidth+8f;
                drawSettingsText(c,suffix,inset+suffixOffset,baseline,size,0xffe5e7ec,false,available-suffixOffset);
            }
            image.prepareToDraw();menuTextures.put(key,image);return image;
        }
        private final RectF menuAccessoryBounds=new RectF();
        private final Paint menuIconPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
        private Bitmap radioOnLabel,radioOffLabel;
        private void prepareMenu(Menu m){
            if(m.sourceHeader==0)m.wifiHeight.aim(menuHeight(m));
            m.header=menuLabel(m.title,m.suffix,POPUP_TITLE_SIZE,true,(int)MENU_HEADER,0f);
            if(!m.description.isEmpty()){
                String key="description|"+m.description;
                m.descriptionLabel=textTextures.get(key);
                if(m.descriptionLabel==null){
                    m.descriptionLabel=textBitmap((int)MENU_WIDTH,36,fg());
                    Canvas descriptionCanvas=textCanvas(m.descriptionLabel);textOpacity=1f;
                    drawSettingsText(descriptionCanvas,m.description,UiGeometry.POPUP_TITLE_INSET,24f,20f,fg(),false,MENU_WIDTH-2*UiGeometry.POPUP_TITLE_INSET);
                    m.descriptionLabel.prepareToDraw();textTextures.put(key,m.descriptionLabel);
                }
            }
            if(m.radioMenu()&&radioOnLabel==null){
                radioOnLabel=menuLabel("Bật","",POPUP_TEXT_SIZE,false,(int)MENU_ROW,72f);
                radioOffLabel=menuLabel("Tắt","",POPUP_TEXT_SIZE,false,(int)MENU_ROW,72f);
            }
            for(int i=0;i<m.items.size();i++){
                boolean network=m.sourceHeader==0&&i>0&&i<m.items.size()-1;
                m.labels.add(network?null:buildMenuRowLabel(m,i,false));
                Item item=m.items.get(i);
                if(item.trailing)prepareTrailingValue(item);
            }
            if(m.sourceHeader==0)prepareWifiLabels(m);
        }
        private void prepareTrailingValue(Item item){
            String key="trailing|"+item.suffix;
            item.accessoryLabel=textTextures.get(key);
            if(item.accessoryLabel!=null)return;
            item.accessoryLabel=textBitmap(110,(int)MENU_ITEM_HEIGHT,fg());
            Canvas valueCanvas=textCanvas(item.accessoryLabel);textOpacity=1f;buttonTextDepth++;
            try{
                configureTextPaint(measurePaint,POPUP_TEXT_SIZE,false);
                float baseline=(MENU_ITEM_HEIGHT-measurePaint.ascent()-measurePaint.descent())/2f;
                text(valueCanvas,item.suffix,110,baseline,POPUP_TEXT_SIZE,fg(),false,Paint.Align.RIGHT);
            }finally{buttonTextDepth--;}
            item.accessoryLabel.prepareToDraw();textTextures.put(key,item.accessoryLabel);
        }
        private Bitmap buildMenuRowLabel(Menu m,int row,boolean network){
            Item item=m.items.get(row);
            return menuLabel(item.title,item.trailing||item.toggle?"":item.suffix,POPUP_TEXT_SIZE,false,(int)MENU_ROW,
                item.trailing?110f:item.toggle||item.iconTile!=null||m.radioMenu()?72f:0f,network?42f:0f);
        }
        private void prepareWifiLabels(Menu m){
            int first=1+(int)Math.min(m.rowOffset(),m.scroll.target);
            int last=(int)Math.ceil(Math.max(m.rowOffset(),m.scroll.target))+m.visibleRows()-1;
            for(int i=1;i<m.items.size()-1;i++){
                if(i<first||i>last)m.labels.set(i,null);
                else if(m.labels.get(i)==null)m.labels.set(i,buildMenuRowLabel(m,i,true));
            }
        }
        private void menuBitmap(Canvas c,Bitmap bitmap,float x,float y,float opacity){
            paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);paint.setDither(true);
            Integer ink=textInks.get(bitmap);if(ink!=null)paint.setColor(ink);
            paint.setAlpha(Math.round(255f*UiGeometry.clamp(opacity,0f,1f)));
            bounds.set(x,y,x+bitmap.getWidth()/TEXT_RASTER_SCALE,y+bitmap.getHeight()/TEXT_RASTER_SCALE);c.drawBitmap(bitmap,null,bounds,paint);
        }
        private void drawMenu(Canvas c){
            Menu m=menu!=null?menu:closingMenu;if(m==null || m.header==null)return;
            float q=UiGeometry.clamp(menuReveal.value,0f,1f);if(q<.001f)return;
            refreshMenuBackdrop(m);glassMaterials.beginSurface(c);
            RectF target=menuPanelRect(m);
            int transform=c.save();
            if(m.anchored()){
                MenuMotion.Frame f=menuMotion(m,target);
                c.translate(f.x-target.centerX(),f.y-target.centerY());
                c.scale(f.scaleX,f.scaleY,target.centerX(),target.centerY());
            }
            float slide=0f;
            if(!m.anchored()){
                SurfaceMotion.resolve(SurfaceMotion.MENU,menuReveal.value,menuReveal.velocity,floatingMenuPose);
                c.translate(0,floatingMenuPose.y);c.scale(floatingMenuPose.scaleX,floatingMenuPose.scaleY,target.centerX(),target.centerY());
            }
            int popup=q==1f?c.save():c.saveLayerAlpha(target.left-26,target.top-26,target.right+26,target.bottom+26,(int)(255*q),Canvas.ALL_SAVE_FLAG);float frost=UiGeometry.clamp(m.frostMix.value,0,1);
            glassMaterials.setLiveRims(edgeRegion==3 && edgeDeformed());
            if(edgeRegion==3)stretchEdge(c,target,.012f);
            glassMaterials.drawBackdrop(c,target.left,target.top+slide,MENU_WIDTH,target.height(),UiGeometry.POPUP_RADIUS,3,0,0,frost);
            c.translate(0,slide);
            glassMaterials.drawDecorationOnly(c,target.left,target.top,MENU_WIDTH,target.height(),UiGeometry.POPUP_RADIUS,3);
            glassMaterials.setLiveRims(false);
            float alpha=UiGeometry.clamp(menuContent.value,0f,1f);
            c.translate(0,(1f-alpha)*8f);
            if(inputMenuOutgoing!=null){
                c.clipRect(target.left,target.top,target.right,target.bottom-MENU_PAD);
                float mix=UiGeometry.clamp(inputMenuChange.value,0f,1f);
                if(mix<.5f)drawMenuRows(c,inputMenuOutgoing,target,alpha*(1f-2f*mix),inputMenuOutgoing.selected,1f);
                else drawMenuRows(c,m,target,alpha*(2f*mix-1f),menuSelection.value,menuRowEmphasis.value);
            }else{
                float emphasis=(m!=menu||dialogAction==null)?menuRowEmphasis.value:0f;
                drawMenuRows(c,m,target,alpha,menuSelection.value,emphasis);
            }
            c.restoreToCount(popup);c.restoreToCount(transform);
        }
        private void drawMenuRows(Canvas c,Menu m,RectF target,float alpha,float selection,float emphasis){
            menuBitmap(c,m.header,target.left,target.top,alpha);
            if(m.descriptionLabel!=null)menuBitmap(c,m.descriptionLabel,target.left,target.top+MENU_HEADER-12f,alpha);
            float busy=m.sourceHeader==0?UiGeometry.clamp(m.wifiBusy.value,0f,1f):0f;
            if(busy>.001f)drawWifiSpinner(c,target.right-MENU_PAD-UiGeometry.POPUP_TEXT_PADDING-17f,
                target.top+UiGeometry.POPUP_TITLE_INSET+14f,alpha*busy);
            float rowsTop=target.top+m.headerHeight();
            float footerY=target.bottom-MENU_PAD-MENU_ITEM_HEIGHT;
            float scroll=m.rowOffset();
            float pressed=UiGeometry.clamp(m.rowPress.value,-.18f,1.12f);
            float firstRowY=rowsTop;
            int viewport=c.save();
            if(m.radioMenu()&&m.separator.value>.001f){
                float y=firstRowY+(MENU_ITEM_HEIGHT+MENU_ROW)*.5f;
                rect(c,target.left+MENU_PAD+UiGeometry.POPUP_TEXT_PADDING,y,target.width()-2*(MENU_PAD+UiGeometry.POPUP_TEXT_PADDING),
                    1.5f,.75f,withOpacity(fg(),alpha*.25f*m.separator.value));
            }
            float highlight=selection>=0f?alpha*emphasis:0f;
            if(highlight>.001f){
                float y=firstRowY+selection*MENU_ROW;
                if(m.sourceHeader==0&&m.wifiHeight.busy())
                    y=m.selected==m.items.size()-1?footerY:Math.min(y,footerY);
                int shape=c.save();
                if(Math.abs(pressed)>.0001f&&m.pressedRow==m.selected){
                    y=m.sourceHeader==0&&m.selected==m.items.size()-1
                        ?footerY:rowsTop+m.rowSlot(m.selected,scroll)*MENU_ROW;
                    scalePressedMenuRow(c,target,y,pressed);
                }
                glassMaterials.drawItem(c,target.left+MENU_PAD,y,MENU_WIDTH-2*MENU_PAD,
                    MENU_ITEM_HEIGHT,UiGeometry.POPUP_ROW_RADIUS,highlight);
                c.restoreToCount(shape);
            }
            if(m.sourceHeader==0){
                int footer=m.items.size()-1;
                drawMenuRow(c,m,target,0,rowsTop,alpha,pressed);
                int clip=c.save();
                c.clipRect(target.left,rowsTop+MENU_ROW-4f,target.right,footerY-4f);
                int start=1+(int)scroll,end=Math.min(footer,start+m.visibleRows()-1);
                float listAlpha=alpha*UiGeometry.clamp(m.wifiListMix.value,0f,1f);
                for(int i=start;i<end;i++)drawMenuRow(c,m,target,i,rowsTop+m.rowSlot(i,scroll)*MENU_ROW,listAlpha,pressed);
                c.restoreToCount(clip);
                drawMenuRow(c,m,target,footer,footerY,alpha,pressed);
            }else for(int i=0;i<m.items.size();i++)drawMenuRow(c,m,target,i,rowsTop+i*MENU_ROW,alpha,pressed);
            c.restoreToCount(viewport);
        }
        private void scalePressedMenuRow(Canvas c,RectF target,float y,float pressed){
            float scale=1f-.035f*pressed;
            c.scale(scale,scale,target.centerX(),y+MENU_ITEM_HEIGHT*.5f);
        }
        private void drawMenuRow(Canvas c,Menu m,RectF target,int i,float y,float alpha,float pressed){
            if(i!=m.pressedRow||Math.abs(pressed)<=.0001f){
                drawMenuRowContent(c,m,target,i,y,alpha);
                return;
            }
            int saved=c.save();
            scalePressedMenuRow(c,target,y,pressed);
            drawMenuRowContent(c,m,target,i,y,alpha);
            c.restoreToCount(saved);
        }
        private void drawMenuRowContent(Canvas c,Menu m,RectF target,int i,float y,float alpha){
            Item item=m.items.get(i);
            float rowAlpha=m.radioMenu()&&i>0&&!(m.sourceHeader==0&&i==m.items.size()-1)
                ?alpha*(.77f+.23f*UiGeometry.clamp(m.switchState.value,0f,1f)):alpha;
            float edge=target.right-MENU_PAD-UiGeometry.POPUP_TEXT_PADDING,cy=y+MENU_ITEM_HEIGHT*.5f;
            if(m.radioMenu()&&i==0){
                float state=UiGeometry.clamp(m.switchState.value,0f,1f);
                float rowOpacity=alpha*(1f-.48f*UiGeometry.clamp(m.wifiBusy.value,0f,1f));
                if(state<.999f)menuBitmap(c,radioOffLabel,target.left,y,rowOpacity*(1f-state));
                if(state>.001f)menuBitmap(c,radioOnLabel,target.left,y,rowOpacity*state);
                drawRadioSwitch(c,edge,cy,state,rowOpacity);
                return;
            }
            Bitmap label=m.labels.get(i);
            if(label!=null){
                if(item.destructive){
                    menuIconPaint.setColor(AppleColors.RED);menuIconPaint.setAlpha(Math.round(255*rowAlpha));
                    menuAccessoryBounds.set(target.left,y,target.left+label.getWidth()/TEXT_RASTER_SCALE,y+label.getHeight()/TEXT_RASTER_SCALE);
                    c.drawBitmap(label,null,menuAccessoryBounds,menuIconPaint);
                }else menuBitmap(c,label,target.left,y,rowAlpha);
            }
            if(item.toggle)drawRadioSwitch(c,edge,cy,m.switchState.value,rowAlpha);
            if(item.trailing){
                menuBitmap(c,item.accessoryLabel,edge-110f,y,rowAlpha);
            }
            if(item.iconTile!=null){
                Bitmap icon=item.iconTile.smallIcon;
                if(icon!=null&&!icon.isRecycled()){
                    int saved=c.save();c.clipRect(edge-40f,cy-20f,edge,cy+20f);
                    float scale=Math.min(40f/icon.getWidth(),40f/icon.getHeight());
                    paint.setAlpha(Math.round(255*rowAlpha));
                    menuAccessoryBounds.set(edge-20f-icon.getWidth()*scale/2f,cy-icon.getHeight()*scale/2f,edge-20f+icon.getWidth()*scale/2f,cy+icon.getHeight()*scale/2f);
                    c.drawBitmap(icon,null,menuAccessoryBounds,paint);paint.setAlpha(255);c.restoreToCount(saved);
                }
            }
            if(m.sourceHeader==0&&i<m.items.size()-1)
                drawWifiSignal(c,target.left+MENU_PAD+UiGeometry.POPUP_TEXT_PADDING+15f,cy,m.wifiNetworks.get(i-1).signal(),fg(),rowAlpha);
            if(m.radioMenu()){
                boolean wifi=item.wifiId>=0;
                boolean oldCheck=i==m.previousChecked||(wifi&&item.wifiId==m.previousConnectedWifi);
                boolean check=i==m.checked||(wifi&&item.wifiId==m.connectedWifi)
                ||(item.connectedWifi&&m.connectedWifi<0);
                boolean oldSpin=wifi&&item.wifiId==m.previousConnectingWifi;
                boolean spin=wifi&&item.wifiId==m.connectingWifi;
                float mix=UiGeometry.clamp(m.statusMix.value,0f,1f);
                float enabled=UiGeometry.clamp(m.switchState.value,0f,1f);
                float checkReveal=oldCheck&&check?1f:check?menuIndicatorEase((mix-.16f)/.84f)
                    :oldCheck?1f-menuIndicatorEase(mix/.68f):0f;
                float checkAlpha=rowAlpha*enabled*checkReveal;
                float spinAlpha=alpha*enabled*((oldSpin?1f-mix:0f)+(spin?mix:0f));
                if(checkAlpha>.001f)drawSolar(c,"check",edge-17f,cy,34f*(.72f+.28f*checkReveal),withOpacity(fg(),checkAlpha));
                if(spinAlpha>.001f)drawWifiSpinner(c,edge-17f,cy,spinAlpha);
            }else if(i==m.checked){
                drawSolar(c,"check",edge-17f,cy,34f,withOpacity(fg(),rowAlpha));
            }
        }
        private float menuIndicatorEase(float value){
            float q=UiGeometry.clamp(value,0f,1f);
            return q*q*(3f-2f*q);
        }
        private void drawRadioSwitch(Canvas c,float edge,float y,float state,float opacity){
            float q=UiGeometry.clamp(state,0f,1f),left=edge-64f;
            int track=Color.rgb(Math.round(170*(1-q)),Math.round(177+(145-177)*q),Math.round(190+(255-190)*q));
            rect(c,left,y-16f,64f,32f,16f,withOpacity(track,opacity));
            rect(c,left+3f+23f*q,y-13f,35f,26f,13f,withOpacity(fg(),opacity));
        }
        private final Paint wifiSignalPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private static final float WIFI_ARC_SWEEP=80f,WIFI_ARC_START=270f-WIFI_ARC_SWEEP*.5f;
        private static final float WIFI_ARC_STROKE=3.5f,WIFI_ARC_GAP=2f,WIFI_TIP_RADIUS=6.25f;
        private final Path wifiSignalTip=createWifiSignalTip();
        private Path createWifiSignalTip(){
            float angle=(float)Math.toRadians(WIFI_ARC_SWEEP*.5f);
            float sin=(float)Math.sin(angle),cos=(float)Math.cos(angle);
            float x=WIFI_TIP_RADIUS*sin,y=-WIFI_TIP_RADIUS*cos;
            float shoulderX=x+1.05f*cos,shoulderY=y+1.05f*sin;
            float r=WIFI_TIP_RADIUS;
            Path tip=new Path();
            tip.arcTo(-r,-r,r,r,WIFI_ARC_START,WIFI_ARC_SWEEP,true);
            tip.quadTo(shoulderX,shoulderY,3.3f,-3.25f);
            tip.lineTo(1.6f,-1.35f);
            tip.quadTo(0f,.55f,-1.6f,-1.35f);
            tip.lineTo(-3.3f,-3.25f);
            tip.quadTo(-shoulderX,shoulderY,-x,y);
            tip.close();
            return tip;
        }
        private void drawWifiSignal(Canvas c,float x,float y,int signal,int ink,float opacity){
            float center=y+9f;
            wifiSignalPaint.setStrokeCap(Paint.Cap.ROUND);
            wifiSignalPaint.setStrokeWidth(WIFI_ARC_STROKE);
            wifiSignalPaint.setStyle(Paint.Style.STROKE);
            for(int level=3;level>=2;level--){
                float r=WIFI_TIP_RADIUS+WIFI_ARC_GAP+WIFI_ARC_STROKE*.5f+(level-2)*(WIFI_ARC_GAP+WIFI_ARC_STROKE);
                wifiSignalPaint.setColor(withOpacity(level<=signal?ink:secondary(),opacity*(level<=signal?1f:.52f)));
                c.drawArc(x-r,center-r,x+r,center+r,WIFI_ARC_START,WIFI_ARC_SWEEP,false,wifiSignalPaint);
            }
            wifiSignalPaint.setStyle(Paint.Style.FILL);
            wifiSignalPaint.setColor(withOpacity(signal>0?ink:secondary(),opacity*(signal>0?1f:.52f)));
            int saved=c.save();
            c.translate(x,center);
            c.drawPath(wifiSignalTip,wifiSignalPaint);
            c.restoreToCount(saved);
        }
        private final Paint wifiSpinnerPaint=new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean wifiSpinnerVisible(){
            if(!resumed||!isRenderingActive()||!wifiMenuOpen())return false;
            if(menu.wifiBusy.value>.001f)return true;
            if(menu.connectingWifi<0)return false;
            int first=1+(int)menu.rowOffset(),last=Math.min(menu.items.size()-1,first+menu.visibleRows()-2);
            for(int i=first;i<last;i++)if(menu.items.get(i).wifiId==menu.connectingWifi)return true;
            return false;
        }
        private final Runnable wifiSpinnerTick=new Runnable(){
            @Override public void run(){
                if(!wifiSpinnerVisible()||motionWasActive)return;
                invalidateOverlay();
                postOnAnimation(this);
            }
        };
        private final SweepGradient wifiSpinnerGradient=new SweepGradient(0,0,
            new int[]{0xfff5f5f7,0x88f5f5f7,0x00f5f5f7,0x00f5f5f7},new float[]{0f,.43f,.85f,1f});
        private void drawWifiSpinner(Canvas c,float x,float y,float opacity){
            int saved=c.save();
            c.translate(x,y);
            c.rotate(-(android.os.SystemClock.uptimeMillis()%900L)*.4f);
            wifiSpinnerPaint.setStyle(Paint.Style.STROKE);
            wifiSpinnerPaint.setStrokeWidth(3.5f);
            wifiSpinnerPaint.setStrokeCap(Paint.Cap.ROUND);
            wifiSpinnerPaint.setShader(wifiSpinnerGradient);
            wifiSpinnerPaint.setAlpha(Math.round(255f*opacity));
            c.drawArc(-11f,-11f,11f,11f,0f,305f,false,wifiSpinnerPaint);
            c.restoreToCount(saved);
        }
        boolean queueExternalLaunch(Tile tile,Runnable action){
            if(launchingTile!=null)return true;
            if(action==null)return false;
            // Resolve the actual source once; the tile might be in the App List,
            // and its position must not change while Android switches Activities.
            lastExternalInDrawer=page==1;
            lastExternalDock=!lastExternalInDrawer||focusDrawerDock;
            lastExternalCx=UiGeometry.centerX(lastExternalDock?dockFocus:gridFocus%6);
            lastExternalCy=lastExternalDock?docTop()+UiGeometry.DOCK_HEIGHT*.5f:
                UiGeometry.rowTop(gridFocus/6,gridScroll.value)+UiGeometry.TILE_MAX_HEIGHT/2f;
            // Reopening the returning app retargets the existing motion instead
            // of teleporting it back to the icon and starting from rest.
            float continuingProgress=returningTile==tile&&!returnWaiting?returnReveal.value:0f;
            float continuingVelocity=returningTile==tile&&!returnWaiting?returnReveal.velocity:0f;
            lastExternalTile=tile;
            leftForExternalApp=false;
            externalLaunchInProgress=false;
            returningTile=null;returnWaiting=false;
            returnReveal.value=0f;returnReveal.target=0f;returnReveal.velocity=0f;
            launchingTile=tile;pendingLaunch=action;launchDispatched=false;
            launchReveal.value=continuingProgress;launchReveal.velocity=continuingVelocity;launchReveal.aim(1f,MotionProfile.LAUNCH_K,MotionProfile.LAUNCH_D);
            captureMorphOrigin(tile);invalidate();return true;
        }
        private final Runnable launchSafety=()->{if(resumed&&launchingTile!=null)resetLaunchMotion();};
        void resetLaunchMotion(){
            handler.removeCallbacks(launchSafety);
            launchingTile=null;pendingLaunch=null;launchDispatched=false;
            launchReveal.value=0f;launchReveal.target=0f;launchReveal.velocity=0f;
            invalidate();
        }
        void cancelHeldInput(){
            touchGesture=false;touchMenu=null;touchTile=null;
            releaseEdge();
            holdingOK=false;longPressed=false;pressStartedInMenu=false;pressStartedInDialog=false;
            handler.removeCallbacks(holdAction);
            press.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);
            tilePress.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);invalidate();
        }
        void onLeaveForExternalApp(){
            returningTile=null;returnWaiting=false;settleReturnState(returnReveal,0f);
            startupStarted=true;startupReveal.value=1f;startupReveal.target=1f;startupReveal.velocity=0f;
            cancelHeldInput();
            // Do not consult launchDispatched here: the handoff runnable can reset
            // it before the lifecycle callback on Android 9.
            if(lastExternalTile!=null && externalLaunchInProgress)leftForExternalApp=true;
        }
        private void settleReturnState(SpringValue spring,float value){spring.value=value;spring.target=value;spring.velocity=0f;}
        private void restoreReturnContext(Tile tile){
            int dock=catalog.dock.indexOf(tile),grid=catalog.grid.indexOf(tile);
            focusHeader=false;
            boolean useDock=dock>=0&&(lastExternalDock||grid<0);
            page=useDock&&!lastExternalInDrawer?0:1;
            focusDrawerDock=useDock&&page==1;
            gridFirstRow=Math.max(0,Math.min(gridFirstRow,
                (catalog.grid.size()+5)/6-UiGeometry.VISIBLE_ROWS));
            if(useDock)dockFocus=dock;
            else if(grid>=0){
                gridFocus=grid;
                if(grid/6<gridFirstRow||grid/6>=gridFirstRow+UiGeometry.VISIBLE_ROWS)
                    gridFirstRow=Math.max(0,grid/6-UiGeometry.VISIBLE_ROWS+1);
            }
            settleReturnState(gridScroll,gridFirstRow);
            settleDrawerPage();
            startupStarted=true;settleReturnState(startupReveal,1f);updateFocus();
        }
        private void settleDrawerPage(){
            float progress=page==1?1f:0f;
            settleReturnState(drawer,progress);settleReturnState(listBlur,progress);
            settleReturnState(drawerFlow.dock,progress);
            for(SpringValue row:drawerFlow.rows)settleReturnState(row,progress);
        }
        private void deferReturnUntilVisible(){
            long delay=returnWindowEntered?32:120;
            returnVisibleAt=android.os.SystemClock.uptimeMillis()+delay;
            if(returnWaiting){handler.removeCallbacks(returnWindowReady);handler.postDelayed(returnWindowReady,delay);}
        }
        private void startVisibleReturn(){
            if(!returnWaiting||returningTile==null||!resumed||!hasWindowFocus()||getWidth()==0||android.os.SystemClock.uptimeMillis()<returnVisibleAt)return;
            if(!returnWindowEntered&&android.os.SystemClock.uptimeMillis()-returnWaitingSince<900)return;
            if(returningTile.image==null&&android.os.SystemClock.uptimeMillis()-returnWaitingSince<1200)return;
            handler.removeCallbacks(returnReadyTimeout);handler.removeCallbacks(returnWindowReady);handler.removeCallbacks(returnEntryFallback);
            returnWaiting=false;captureMorphOrigin(returningTile);
            returnReveal.aim(0f,MotionProfile.RETURN_K,MotionProfile.RETURN_D);
            lastFrame=0L;
            if(uiSounds!=null)uiSounds.returnHome();
            Log.i(TAG,"return.motion.start source="+returningTile.id);
        }
        void onReturnToHome(){
            resetLaunchMotion();
            if(returningTile!=null)return;
            boolean ownLaunch=leftForExternalApp,durable=pendingReturnFeedback(),cameFromApp=ownLaunch||durable;
            leftForExternalApp=false;
            if(durable&&!ownLaunch){
                String origin=returnFeedback.getString("origin_id",null);
                lastExternalTile=origin==null?null:catalog.lookup(origin);
                gridFirstRow=returnFeedback.getInt("origin_row",0);
                lastExternalDock=returnFeedback.getBoolean("origin_dock",catalog.dock.contains(lastExternalTile));
                lastExternalInDrawer=returnFeedback.getBoolean("origin_drawer",!lastExternalDock);
            }
            if(lastExternalTile!=null&&(lastExternalTile.retired||lastExternalTile.packageName==null))lastExternalTile=null;
            if(cameFromApp&&lastExternalTile!=null&&!appsNeedsHome){
                overridePendingTransition(0,0);
                restoreReturnContext(lastExternalTile);
                returningTile=lastExternalTile;returnWaiting=true;returnDraws=0;
                returnWaitingSince=android.os.SystemClock.uptimeMillis();
                deferReturnUntilVisible();
                handler.postDelayed(returnReadyTimeout,1200);handler.postDelayed(returnEntryFallback,900);
                settleReturnState(returnReveal,1f);lastFrame=0L;
                // Flatten and queue the source upload while the window is still
                // waiting to enter, not on the VSYNC that begins the spring.
                if(lastExternalTile.image!=null)captureMorphOrigin(lastExternalTile);
                invalidateScene();
                scheduleArtworkWarmup();invalidate();
            }else if(cameFromApp&&uiSounds!=null)uiSounds.returnHome();
            externalLaunchInProgress=false;
        }
        private final RectF morphOrigin=new RectF(),morphBounds=new RectF(),morphCrop=new RectF(),morphDamage=new RectF();
        private final Matrix morphMatrix=new Matrix();
        private Bitmap morphBitmap,morphTexture,morphTextureSource;
        private Tile previewWanted;
        private boolean previewWorkPending;
        private int previewEpoch;
        private long detailedPreviewBuilds;
        private void scheduleFocusedPreparation(Tile tile){
            if(previewWanted==tile)return;
            previewWanted=tile;++previewEpoch;handler.removeCallbacks(focusedPreparation);
            if(tile!=null&&tile.packageName!=null)handler.postDelayed(focusedPreparation,250);
        }
        private boolean canPrepareFocused(){
            return resumed&&!isDestroyed()&&!motionWasActive&&!holdingOK&&!moveMode&&menu==null&&closingMenu==null&&launchingTile==null&&returningTile==null;
        }
        private final Runnable focusedPreparation=new Runnable(){
            @Override public void run(){
                Tile tile=previewWanted;
                if(!resumed||tile==null||tile.packageName==null||tile.retired)return;
                if(tile.image==null||!canPrepareFocused()||previewWorkPending){handler.postDelayed(this,180);return;}
                if(morphTextureSource==tile.image&&morphTexture!=null&&morphTexture.getWidth()>=1016)return;
                Bitmap source=tile.image;int epoch=previewEpoch,kind=tile.artworkKind;
                String name=tile.packageName,label=tile.label;
                android.content.ComponentName component=tile.launchIntent==null?null:tile.launchIntent.getComponent();
                if(component==null)return;
                previewWorkPending=true;
                maintenanceWorker.execute(()->{
                    Tile artwork=null;
                    try{
                        android.app.ActivityManager manager=getSystemService(android.app.ActivityManager.class);
                        android.app.ActivityManager.MemoryInfo memory=new android.app.ActivityManager.MemoryInfo();manager.getMemoryInfo(memory);
                        if(!memory.lowMemory&&memory.availMem-memory.threshold>=64L*1024*1024)artwork=catalog.previewArtwork(name,label,component,kind);
                    }catch(RuntimeException|android.content.pm.PackageManager.NameNotFoundException|OutOfMemoryError error){Log.w(TAG,"Preview source unavailable",error);}
                    Tile descriptor=artwork;
                    handler.post(()->{
                        if(descriptor==null||kind!=2&&descriptor.artwork==null){previewWorkPending=false;return;}
                        if(epoch!=previewEpoch||tile.image!=source||!canPrepareFocused()){
                            previewWorkPending=false;if(resumed)handler.postDelayed(this,350);return;
                        }
                        menuLabel(tile.label,"",POPUP_TITLE_SIZE,true,(int)MENU_HEADER,0f);
                        Bitmap raw;
                        try{
                            raw=Bitmap.createBitmap(TILE_BITMAP_W*2,TILE_BITMAP_H*2,Bitmap.Config.ARGB_8888);
                            Canvas c=new Canvas(raw);c.scale(2,2);c.drawColor(0xff34343d);
                            if(kind==2)drawArtworkLabelFallback(c,raw,label);
                            else drawArtworkDrawable(c,raw,descriptor.artwork,descriptor.banner,name);
                        }catch(RuntimeException|OutOfMemoryError error){previewWorkPending=false;Log.w(TAG,"Preview raster unavailable",error);return;}
                        int i=0;for(int y=1;y<5;y++)for(int x=1;x<9;x++)morphSamples[i++]=source.getPixel(source.getWidth()*x/9,source.getHeight()*y/5);
                        int fill=ArtworkDetector.dominantFillColor(morphSamples,0xff202024);
                        maintenanceWorker.execute(()->{
                            Bitmap masked=null,result=null;
                            try{
                                masked=artworkMasker.mask(raw,false);result=Bitmap.createBitmap(masked.getWidth(),masked.getHeight(),Bitmap.Config.ARGB_8888);
                                Canvas c=new Canvas(result);c.drawColor(fill);c.drawBitmap(masked,0,0,null);result.setHasAlpha(false);result.setHasMipMap(true);
                            }catch(RuntimeException|OutOfMemoryError error){Log.w(TAG,"Preview texture unavailable",error);if(result!=null){result.recycle();result=null;}}
                            finally{raw.recycle();if(masked!=null)masked.recycle();artworkMasker.clear();}
                            Bitmap ready=result;
                            handler.post(()->{
                                previewWorkPending=false;
                                if(ready==null||epoch!=previewEpoch||tile.image!=source||!canPrepareFocused()){
                                    if(ready!=null)ready.recycle();if(resumed)handler.postDelayed(this,350);return;
                                }
                                ready.prepareToDraw();morphTexture=ready;morphTextureSource=source;morphFill=fill;morphBitmap=ready;
                                morphShader=new BitmapShader(ready,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);detailedPreviewBuilds++;
                            });
                        });
                    });
                });
            }
        };
        private BitmapShader morphShader;
        private int morphFill=0xff202024;
        private final android.graphics.PorterDuffColorFilter[] morphDarkFilters=new android.graphics.PorterDuffColorFilter[256];
        private RectF currentTileBounds(Tile tile){RectF result=new RectF();readTileBounds(tile,result);return result;}
        private void readTileBounds(Tile tile,RectF result){
            TileNode node=tileNodes.get(tile.id);
            if(node==null){result.set(lastExternalCx-126,lastExternalCy-71,lastExternalCx+126,lastExternalCy+71);return;}
            float cx=(node.getX()+node.getPivotX()-canvasLeft)/canvasScale,cy=(node.getY()+node.getPivotY()-canvasTop)/canvasScale;
            float w=252f*node.getScaleX()/canvasScale,h=142f*node.getScaleY()/canvasScale;
            result.set(cx-w/2,cy-h/2,cx+w/2,cy+h/2);
        }
        private void captureMorphOrigin(Tile tile){
            readTileBounds(tile,morphOrigin);
            if(tile.image!=null&&morphTextureSource!=tile.image){
                Bitmap image=tile.image;int idx=0;
                for(int y=1;y<5;y++)for(int x=1;x<9;x++)morphSamples[idx++]=image.getPixel(image.getWidth()*x/9,image.getHeight()*y/5);
                morphFill=ArtworkDetector.dominantFillColor(morphSamples,morphFill);
                if(morphTextureSource!=image){
                    // Flatten the transparent tile gutter once. The moving surface
                    // is then one opaque texture pass instead of fill + alpha image.
                    Bitmap texture=Bitmap.createBitmap(image.getWidth(),image.getHeight(),Bitmap.Config.ARGB_8888);
                    Canvas surface=new Canvas(texture);surface.drawColor(morphFill);surface.drawBitmap(image,0f,0f,null);
                    texture.setHasAlpha(false);texture.prepareToDraw();
                    morphTexture=texture;morphTextureSource=image;
                    morphBitmap=texture;morphShader=new BitmapShader(texture,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
                }
            }
        }
        private final float[] morphFrame=new float[12];
        private void drawArtworkMorph(Canvas c,Tile tile,RectF origin,float progress,boolean opening){
            Bitmap image=morphTextureSource==tile.image?morphTexture:tile.image;
            float imgW=image==null?508f:image.getWidth(),imgH=image==null?288f:image.getHeight();
            SurfaceMorph.resolveRenderFrame(origin.left,origin.top,origin.right,origin.bottom,progress,opening,morphFill,imgW,imgH,morphFrame);
            morphBounds.set(morphFrame[0],morphFrame[1],morphFrame[2],morphFrame[3]);
            float p=morphFrame[4],radius=morphFrame[5],dark=morphFrame[6];
            float w=morphBounds.width(),h=morphBounds.height();
            if(p<=0f&&tile.image!=null){
                // Use exactly the native tile's masked pixels, gutter and tint at
                // handoff and through the rebound. Signed spring displacement
                // continues moving/scaling these same pixels past equilibrium.
                bounds.set(morphBounds.left-w/252f,morphBounds.top-h/142f,morphBounds.right+w/252f,morphBounds.bottom+h/142f);
                paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);
                paint.setColorFilter(focusTints[Math.round(UiGeometry.clamp(tile.scale.value,0f,1f)*64)]);
                c.drawBitmap(tile.image,null,bounds,paint);paint.setColorFilter(null);return;
            }
            int fill=Float.floatToRawIntBits(morphFrame[7]);
            paint.reset();paint.setAntiAlias(true);paint.setColor(fill);
            // The last opening frames are quantized to solid black already.
            // Avoid sampling a large texture through an opaque black filter.
            if(image!=null&&!image.hasAlpha()&&Math.round(255f*dark)==255){paint.setColor(Color.BLACK);drawMorphShape(c,radius,p,paint);return;}
            // HWUI has an analytic round-rect renderer. A changing full-screen
            // polygon otherwise tessellates and uploads a new mask every VSYNC.
            if(image==null)drawMorphShape(c,radius,p,paint);
            if(image!=null){
                if(morphBitmap!=image){morphBitmap=image;morphShader=new BitmapShader(image,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);}
                morphCrop.set(morphFrame[8],morphFrame[9],morphFrame[10],morphFrame[11]);
                morphMatrix.setRectToRect(morphCrop,morphBounds,Matrix.ScaleToFit.FILL);
                morphShader.setLocalMatrix(morphMatrix);paint.reset();paint.setAntiAlias(true);paint.setFilterBitmap(true);paint.setShader(morphShader);
                if(dark>0){
                    int alpha=Math.round(255*dark);
                    if(morphDarkFilters[alpha]==null)morphDarkFilters[alpha]=new android.graphics.PorterDuffColorFilter(alpha<<24,android.graphics.PorterDuff.Mode.SRC_ATOP);
                    paint.setColorFilter(morphDarkFilters[alpha]);
                }
                drawMorphShape(c,radius,p,paint);paint.setShader(null);paint.setColorFilter(null);
            }
        }
        private final Path morphPath=new Path();
        private void drawMorphShape(Canvas c,float radius,float progress,Paint brush){
            if(progress>=.18f){c.drawRoundRect(morphBounds,radius,radius,brush);return;}
            // Only the small endpoint surface needs a changing path. Keep the
            // inexpensive analytic round-rect for the large part of the motion.
            UiGeometry.squircleVertices(morphBounds.left,morphBounds.top,morphBounds.right,morphBounds.bottom,radius,SurfaceMorph.artworkCornerExponent(progress),squircleVertices);
            Path path=morphPath;path.rewind();path.moveTo(squircleVertices[0],squircleVertices[1]);
            for(int i=2;i<266;i+=2)path.lineTo(squircleVertices[i],squircleVertices[i+1]);
            path.close();c.drawPath(path,brush);
        }
        private void drawReturnMorph(Canvas c){
            if(returningTile==null||returnWaiting&&returningTile.image==null)return;
            if(!returnWaiting&&resumed&&hasWindowFocus())returnDraws++;
            readTileBounds(returningTile,morphOrigin);
            drawArtworkMorph(c,returningTile,morphOrigin,returnReveal.value,false);
        }
        private void drawLaunchMorph(Canvas c){
            if(launchingTile!=null)drawArtworkMorph(c,launchingTile,morphOrigin,launchReveal.value,true);
        }
        private void startMove(boolean dock){
            Tile picked=(dock?catalog.dock:catalog.grid).get(dock?dockFocus:gridFocus);
            if(picked.isEmpty())return;
            clearEdgeOnContextSwitch();
            moveMode=true;moveDock=dock;showToast("Di chuyển để sắp xếp ứng dụng");
            if(page==0){page=1;focusDrawerDock=true;drawer.aim(1f,MotionProfile.DRAWER_OPEN_K,MotionProfile.DRAWER_OPEN_D);}
            press.aim(0f,MotionProfile.PRESS_OUT_K,MotionProfile.PRESS_OUT_D);invalidate();
        }
        private void stopMove(){clearEdgeOnContextSwitch();moveMode=false;invalidate();}
        private HashMap<String,float[]> visualPositions(boolean dock){
            HashMap<String,float[]> result=new HashMap<>();
            ArrayList<Tile> source=dock?catalog.dock:catalog.grid;
            for(int i=0;i<source.size();i++){
                Tile tile=source.get(i);
                result.put(tile.id,new float[]{UiGeometry.centerX(i%6)+tile.offsetX.value,
                    (dock?docTop()+UiGeometry.DOCK_HEIGHT/2f:UiGeometry.rowTop(i/6,gridScroll.value)+UiGeometry.TILE_MAX_HEIGHT/2f+rowOffset(i/6))+tile.offsetY.value,dock?1f:0f});
            }
            return result;
        }
        private void reflow(boolean dock,HashMap<String,float[]> before){
            ArrayList<Tile> source=dock?catalog.dock:catalog.grid;
            for(int i=0;i<source.size();i++){
                Tile tile=source.get(i);
                float[] old=before.get(tile.id);
                tile.exiting=false;
                if(old==null){tile.presence.value=0f;tile.presence.velocity=0f;tile.presence.aim(1f);continue;}
                if(old.length>2 && old[2]!=(dock?1f:0f))tile.traveling=true;
                float x=UiGeometry.centerX(i%6);
                float y=dock?docTop()+UiGeometry.DOCK_HEIGHT/2f:UiGeometry.rowTop(i/6,gridScroll.value)+UiGeometry.TILE_MAX_HEIGHT/2f+rowOffset(i/6);
                tile.offsetX.value=old[0]-x;tile.offsetY.value=old[1]-y;
                tile.offsetX.aim(0f);tile.offsetY.aim(0f);
            }
        }
        private void drawTravelingTiles(Canvas c){
            for(Tile tile:catalog.all){
                if(!tile.traveling)continue;
                int index=catalog.dock.indexOf(tile);boolean dock=index>=0;
                if(!dock)index=catalog.grid.indexOf(tile);
                if(index<0)continue;
                float x=UiGeometry.centerX(index%6)+tile.offsetX.value;
                float y=(dock?docTop()+UiGeometry.DOCK_HEIGHT/2f:UiGeometry.rowTop(index/6,gridScroll.value)+UiGeometry.TILE_MAX_HEIGHT/2f+rowOffset(index/6))+tile.offsetY.value;
                drawTile(c,tile,x,y,tile.scale.value,0f,dock);
            }
        }
        private boolean handleMoveKey(int code){
            int position=moveDock?dockFocus:gridFocus;
            int count=moveDock?catalog.dock.size():catalog.grid.size();
            if(count==0)return true;
            Tile picked=(moveDock?catalog.dock:catalog.grid).get(position);
            HashMap<String,float[]> before=allPositions();
            int target=position;
            if(code==KeyEvent.KEYCODE_DPAD_UP && moveDock){
                if(page==0){page=1;drawer.aim(1f,MotionProfile.DRAWER_OPEN_K,MotionProfile.DRAWER_OPEN_D);}
                return true;
            }
            if(code==KeyEvent.KEYCODE_DPAD_UP && !moveDock && position<6){
                catalog.moveGridToDock(position,position%6);
                moveDock=true;focusDrawerDock=true;dockFocus=catalog.dock.indexOf(picked);
            }else if(code==KeyEvent.KEYCODE_DPAD_DOWN && moveDock){
                int to=Math.min(position,catalog.grid.size());
                catalog.moveDockToGrid(position,to);
                moveDock=false;focusDrawerDock=false;gridFocus=catalog.grid.indexOf(picked);
                page=1;drawer.aim(1f,MotionProfile.DRAWER_OPEN_K,MotionProfile.DRAWER_OPEN_D);
            }else{
                if(code==KeyEvent.KEYCODE_DPAD_LEFT && position>0)target--;
                else if(code==KeyEvent.KEYCODE_DPAD_RIGHT && position+1<count)target++;
                else if(code==KeyEvent.KEYCODE_DPAD_UP && !moveDock)target=Math.max(0,position-6);
                else if(code==KeyEvent.KEYCODE_DPAD_DOWN && !moveDock)target=Math.min(count-1,position+6);
                if(target==position)return true;
                if(moveDock){catalog.moveDock(position,target);dockFocus=catalog.dock.indexOf(picked);}
                else{catalog.moveGrid(position,target);gridFocus=catalog.grid.indexOf(picked);}
            }
            if(!moveDock){
                int row=gridFocus/6;
                if(row<gridFirstRow)gridFirstRow=row;
                if(row>=gridFirstRow+UiGeometry.VISIBLE_ROWS)gridFirstRow=row-UiGeometry.VISIBLE_ROWS+1;
                gridScroll.aim(gridFirstRow);
            }
            reflow(true,before);reflow(false,before);return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override public boolean onTouchEvent(MotionEvent event){
            boolean click=event.getAction()==MotionEvent.ACTION_UP&&holdingOK&&!longPressed;
            String before=focusSoundTarget();boolean handled=handleTouchEvent(event);
            if(event.getAction()==MotionEvent.ACTION_DOWN)playFocusChange(before);
            if(click&&handled)performClick();
            return handled;
        }
        private boolean touchGesture;
        private Menu touchMenu;
        private Tile touchTile;
        private int touchRow=-1,touchHeader=-1,touchDialogEpoch=-1,touchPage;
        private boolean handleTouchEvent(MotionEvent event){
            if(event.getAction()==MotionEvent.ACTION_CANCEL){cancelHeldInput();return true;}
            if(event.getAction()!=MotionEvent.ACTION_UP&&event.getAction()!=MotionEvent.ACTION_DOWN)return true;
            float scale=Math.min(getWidth()/UiGeometry.WIDTH,getHeight()/UiGeometry.HEIGHT);
            if(scale<=0)return true;
            float x=(event.getX()-(getWidth()-UiGeometry.WIDTH*scale)/2f)/scale;
            float y=(event.getY()-(getHeight()-UiGeometry.HEIGHT*scale)/2f)/scale;
            if(event.getAction()==MotionEvent.ACTION_DOWN){
                touchGesture=true;touchMenu=menu;touchTile=null;touchPage=page;
                touchRow=menu==null?-1:menuRowAt(menu,x,y);
                touchHeader=page==0?headerHit(x,y):-1;
                touchDialogEpoch=dialogAction==null?-1:dialogBackdropEpoch;
                if(dialogAction==null&&menu==null){
                    if(y>docTop()&&y<docTop()+UiGeometry.DOCK_HEIGHT){int index=columnAt(x);if(index<catalog.dock.size())touchTile=catalog.dock.get(index);}
                    else if(page==1){int index=Math.max(0,rowAt(y))*6+columnAt(x);if(index<catalog.grid.size())touchTile=catalog.grid.get(index);}
                    if(page==0&&headerHit(x,y)>=0){focusHeader=true;headerSelection=headerHit(x,y);updateFocus();}
                    else if(y>docTop()&&y<docTop()+UiGeometry.DOCK_HEIGHT){dockFocus=columnAt(x);focusHeader=false;if(page==1)focusDrawerDock=true;}
                    else if(page==1){int rowIndex=rowAt(y);int idx=Math.max(0,rowIndex)*6+columnAt(x);if(idx<catalog.grid.size()){gridFocus=idx;focusDrawerDock=false;}}
                }else if(menu!=null&&menuRowAt(menu,x,y)>=0){
                    focusMenuRow(menuRowAt(menu,x,y));
                }
                if(dialogAction!=null){
                    RectF panel=dialogRect();
                    dialogPressedIndex=dialogButtonRect(panel,0).contains(x,y)?0:!dialogButton.isEmpty()&&dialogButtonRect(panel,1).contains(x,y)?1:-1;
                    if(dialogPressedIndex>=0)dialogConfirm=dialogPressedIndex==1;
                }
                holdingOK=true;longPressed=false;pressStartedInDialog=dialogAction!=null;
                pressStartedInMenu=!pressStartedInDialog&&menu!=null&&menuRowAt(menu,x,y)>=0;
                if(pressStartedInMenu)menu.pressedRow=menu.selected;
                press.aim(1f);
                if(dialogAction==null&&menu==null)handler.postDelayed(holdAction,440);
                invalidate();return true;
            }
            if(!touchGesture)return true;
            touchGesture=false;Menu pressedMenu=touchMenu;Tile pressedTile=touchTile;touchMenu=null;touchTile=null;
            holdingOK=false;handler.removeCallbacks(holdAction);press.aim(0f);invalidate();
            if(longPressed){longPressed=false;return true;}
            if(touchDialogEpoch>=0&&(dialogAction==null||touchDialogEpoch!=dialogBackdropEpoch))return true;
            if(pressedMenu!=null&&menu!=pressedMenu)return true;
            if(pressedMenu==null&&touchDialogEpoch<0&&(menu!=null||dialogAction!=null))return true;
            if(menu!=null){
                int row=menuRowAt(menu,x,y);
                int header=menu.sourceHeader>=0?headerHit(x,y):-1;
                if(row>=0){if(row==touchRow){focusMenuRow(row);selectMenuItem();}}
                else if(header>=0){if(header==touchHeader){if(header!=menu.sourceHeader)closeMenu();headerSelection=header;activateHeader();}}
                else closeMenu();
                return true;
            }
            if(dialogAction!=null){
                RectF panel=dialogRect();
                boolean fire=dialogPressedIndex==1&&!dialogButton.isEmpty()&&dialogButtonRect(panel,1).contains(x,y);
                if(fire||dialogPressedIndex==0&&dialogButtonRect(panel,0).contains(x,y)){
                    if(uiSounds!=null)uiSounds.press();
                    Runnable action=dialogAction;dismissDialog();if(fire)action.run();
                }
                return true;
            }
            if(page==0&&headerHit(x,y)>=0){if(touchHeader==headerHit(x,y)){headerSelection=touchHeader;activateHeader();}return true;}
            float top=docTop();
            if(y>top&&y<top+UiGeometry.DOCK_HEIGHT){
                int idx=columnAt(x);if(touchPage!=page||idx>=catalog.dock.size()||catalog.dock.get(idx)!=pressedTile)return true;dockFocus=idx;focusHeader=false;
                if(page==1)focusDrawerDock=true;
                shortPress();invalidate();return true;
            }
            if(page==1){
                int rowIndex=rowAt(y);
                int idx=Math.max(0,rowIndex)*6+columnAt(x);
                if(idx<catalog.grid.size()&&touchPage==page&&catalog.grid.get(idx)==pressedTile){
                    gridFocus=idx;focusDrawerDock=false;shortPress();invalidate();
                }
            }
            return true;
        }
        private int menuRowAt(Menu m,float x,float y){
            RectF rect=menuPanelRect(m);
            float offset=y-rect.top-m.headerHeight();
            if(x<rect.left+MENU_PAD||x>=rect.right-MENU_PAD||offset<0||offset>=m.visibleRows()*MENU_ROW)return -1;
            int slot=(int)(offset/MENU_ROW);
            int row=slot;
            if(m.sourceHeader==0){
                float footer=rect.bottom-MENU_PAD-MENU_ITEM_HEIGHT;
                if(y>=footer)return y<footer+MENU_ITEM_HEIGHT?m.items.size()-1:-1;
                else if(slot>0){
                    offset+=m.rowOffset()*MENU_ROW;
                    row=(int)(offset/MENU_ROW);
                    if(row>=m.items.size()-1)return -1;
                }
            }
            return row<m.items.size()&&m.rowEnabled(row)&&offset%MENU_ROW<MENU_ITEM_HEIGHT?row:-1;
        }
        private int rowAt(float y){
            int nearest=0;float distance=Float.MAX_VALUE;
            for(int row=0;row<(catalog.grid.size()+5)/6;row++){
                float center=UiGeometry.rowTop(row,gridScroll.value)+71+rowOffset(row);
                if(Math.abs(y-center)<distance){nearest=row;distance=Math.abs(y-center);}
            }
            return nearest;
        }
        private int columnAt(float x){
            int result=0;float distance=Float.MAX_VALUE;
            for(int i=0;i<6;i++){
                float d=Math.abs(x-UiGeometry.centerX(i));
                if(d<distance){distance=d;result=i;}
            }
            return result;
        }
    }
}

package dev.pdmv.os;

import android.content.*;
import android.content.pm.*;
import android.content.res.Resources;
import android.graphics.BitmapFactory;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import java.io.InputStream;
import java.util.*;
import android.util.Log;

/** Catalog, stable custom grid order, and persistent dock order. No package disabling. */
final class TileRepository {
    private static final String TAG="pdmvOS.Catalog";
    private static final String DEFAULT_DOCK="app:com.google.android.youtube.tv|app:com.apple.atve.androidtv.appletv|app:com.viettel.tv360.tv";
    private final Context context;
    private final SharedPreferences prefs;
    private Map<String,Long> packageRevisions=Collections.emptyMap();
    final ArrayList<Tile> dock=new ArrayList<>();
    final ArrayList<Tile> grid=new ArrayList<>();
    final ArrayList<Tile> all=new ArrayList<>();
    TileRepository(Context context,SharedPreferences prefs){
        this.context=context;this.prefs=prefs;refresh();
    }
    private Tile shortcut(String id,String label){return new Tile(id,label);}
    private record Known(long packageRevision,String label,boolean preparationAttempted,boolean hasArtwork){}
    private Map<String,Known> knownEntries(){
        HashMap<String,Known> known=new HashMap<>();
        for(Tile tile:all)known.put(tile.id,new Known(tile.packageRevision,tile.label,tile.preparationAttempted,tile.artwork!=null));
        return known;
    }
    void refresh(){refresh(readPackageRevisions());}
    Runnable pendingRefresh(boolean force){
        return prepareRefresh(force).get();
    }
    /** Capture only immutable metadata on UI; package IPC and resource loading run on IO. */
    java.util.function.Supplier<Runnable> prepareRefresh(boolean force){
        Map<String,Long> previousRevisions=packageRevisions;
        Map<String,Known> known=knownEntries();
        return ()->{
            Map<String,Long> revisions=readPackageRevisions();
            if(!force&&revisions.equals(previousRevisions))return null;
            List<Tile> entries=readEntries(revisions,known);
            return ()->applyEntries(revisions,entries);
        };
    }
    private Map<String,Long> readPackageRevisions(){
        Map<String,Long> revisions=new HashMap<>();
        for(PackageInfo info:context.getPackageManager().getInstalledPackages(0))
            revisions.put(info.packageName,info.lastUpdateTime);
        return revisions;
    }
    private void refresh(Map<String,Long> revisions){
        applyEntries(revisions,readEntries(revisions,knownEntries()));
    }
    private List<Tile> readEntries(Map<String,Long> revisions,Map<String,Known> known){
        final PackageManager pm=context.getPackageManager();
        ArrayList<Tile> entries=new ArrayList<>();
        Intent leanback=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER);
        List<ResolveInfo> info;
        try{info=pm.queryIntentActivities(leanback,0);}catch(Throwable queryError){
            Log.e(TAG,"Cannot query Leanback activities",queryError);info=Collections.emptyList();
        }
        if(info==null)info=Collections.emptyList();
        HashSet<String> seen=new HashSet<>();
        for(ResolveInfo r:info){
            try{
                if(r==null||r.activityInfo==null)continue;
                String name=r.activityInfo.packageName;
                if(name==null||name.equals(context.getPackageName())||!seen.add(name))continue;
                CharSequence label;
                try{label=r.loadLabel(pm);}catch(Throwable labelError){label=name;}
                String title=label==null?name:label.toString();
                Known old=known.get("app:"+name);Tile tile=new Tile("app:"+name,title);
                Long knownRevision=revisions.get(name);
                long revision=knownRevision!=null?knownRevision:pm.getPackageInfo(name,0).lastUpdateTime;
                boolean reload=old==null||old.packageRevision!=revision||(!old.preparationAttempted&&!old.hasArtwork)||!old.label.equals(title);
                tile.label=title;tile.packageName=name;tile.retired=false;tile.installPlaceholder=false;
                tile.launchIntent=new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
                    .setPackage(name).setComponent(new ComponentName(name,r.activityInfo.name)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                tile.packageRevision=revision;tile.presence.aim(1f);
                tile.preparationAttempted=!reload;
                tile.uninstallable=(r.activityInfo.applicationInfo.flags & ApplicationInfo.FLAG_SYSTEM)==0;
                if(reload){tile.artwork=null;tile.banner=false;tile.preparationAttempted=false;
                    loadArtwork(tile,r);
                }
                entries.add(tile);
            }catch(Throwable packageError){
                Log.w(TAG,"Skipping broken launcher entry",packageError);
            }
        }
        return entries;
    }
    private void loadArtwork(Tile tile,ResolveInfo r){
        PackageManager pm=context.getPackageManager();String name=tile.packageName;
        // Keep vendor drawables as the fallback; raster assets are upgraded below without
        // density upscaling. A broken package must never prevent Home from starting.
        if(r.activityInfo.banner!=0){
            try{
                Resources res=pm.getResourcesForApplication(name);
                tile.artwork=res.getDrawableForDensity(r.activityInfo.banner,320,null);
            }catch(Throwable ignored){}
        }
        if(tile.artwork==null)try{tile.artwork=r.activityInfo.loadBanner(pm);}catch(Throwable ignored){}
        if(tile.artwork==null)try{tile.artwork=pm.getApplicationBanner(name);}catch(Throwable ignored){}
        if(tile.artwork!=null)tile.banner=true;
        if(tile.artwork==null)try{tile.artwork=r.loadIcon(pm);}catch(Throwable ignored){}
        if(tile.artwork==null)try{tile.artwork=pm.getApplicationIcon(name);}catch(Throwable ignored){}
        int resource=tile.banner?(r.activityInfo.banner!=0?r.activityInfo.banner:r.activityInfo.applicationInfo.banner)
            :(r.activityInfo.icon!=0?r.activityInfo.icon:r.activityInfo.applicationInfo.icon);
        if(resource!=0&&tile.artwork instanceof BitmapDrawable)try{
            Context pkg=context.createPackageContext(name,0);
            android.content.res.Configuration config=new android.content.res.Configuration(pkg.getResources().getConfiguration());config.densityDpi=640;
            Resources resources=pkg.createConfigurationContext(config).getResources();
            BitmapFactory.Options options=new BitmapFactory.Options();options.inJustDecodeBounds=true;options.inScaled=false;
            BitmapFactory.decodeResource(resources,resource,options);
            Bitmap current=((BitmapDrawable)tile.artwork).getBitmap();
            if(options.outWidth>0&&options.outHeight>0){
                int sample=1;while(options.outWidth/sample>1536||options.outHeight/sample>1536)sample*=2;
                if((long)(options.outWidth/sample)*(options.outHeight/sample)>(long)current.getWidth()*current.getHeight()){
                    options.inJustDecodeBounds=false;options.inSampleSize=sample;
                    Bitmap original=BitmapFactory.decodeResource(resources,resource,options);
                    if(original!=null)tile.artwork=new BitmapDrawable(context.getResources(),original);
                }
            }
        }catch(Throwable ignored){}
        try(InputStream input=context.getAssets().open("artwork/"+name+".png")){
            Bitmap image=BitmapFactory.decodeStream(input);
            if(image!=null){tile.artwork=new BitmapDrawable(context.getResources(),image);tile.banner=true;}
        }catch(Throwable ignored){}
    }
    Tile previewArtwork(String name,String label,ComponentName component,int kind)throws PackageManager.NameNotFoundException{
        Tile tile=new Tile("preview:"+name,label);tile.packageName=name;
        if(kind==2)return tile;
        PackageManager pm=context.getPackageManager();
        if(kind==1){tile.artwork=pm.getApplicationIcon(name);return tile;}
        ResolveInfo info=new ResolveInfo();info.activityInfo=pm.getActivityInfo(component,0);
        loadArtwork(tile,info);return tile;
    }
    private void applyEntries(Map<String,Long> revisions,List<Tile> entries){
        HashMap<String,Tile> previous=new HashMap<>();
        for(Tile tile:all)previous.putIfAbsent(tile.id,tile);
        dock.clear();grid.clear();all.clear();
        for(Tile entry:entries){
            Tile tile=previous.remove(entry.id);
            if(tile==null)tile=entry;
            else{
                // A tile may have finished preparation while its scan was in flight.
                boolean reload=tile.packageRevision!=entry.packageRevision||!tile.label.equals(entry.label);
                if(reload){tile.image=null;tile.smallIcon=null;tile.shader=null;tile.preparationAttempted=false;}
                if(reload||!tile.preparationAttempted&&entry.artwork!=null){tile.artwork=entry.artwork;tile.banner=entry.banner;}
                tile.label=entry.label;tile.packageName=entry.packageName;tile.packageRevision=entry.packageRevision;
                tile.launchIntent=entry.launchIntent;
                tile.uninstallable=entry.uninstallable;tile.retired=false;tile.installPlaceholder=false;tile.presence.aim(1f);
            }
            all.add(tile);
        }
        boolean removed=false;
        for(Tile tile:previous.values())if(!tile.isEmpty()){
            if(!(tile.installPlaceholder&&tile.installSessionId>=0)){
                removed=removed||!tile.retired;tile.retired=true;tile.installSessionId=-1;
            }
            all.add(tile);
        }
        all.sort((a,b)->a.label.compareToIgnoreCase(b.label));
        String defaults=DEFAULT_DOCK;
        for(String id:prefs.getString("dock",defaults).split("\\|")){
            Tile tile=lookup(id);
            if(tile!=null&&!tile.retired&&!hidden(tile)&&!dock.contains(tile)&&dock.size()<UiGeometry.COLUMNS)dock.add(tile);
        }
        for(int i=0;i<6;i++){
            Tile empty=previous.get("empty:"+i);all.add(empty==null?shortcut("empty:"+i,"Ghim ứng dụng"):empty);
        }
        fillEmptySlots();
        refreshGrid();
        if(removed)prefs.edit().putString("dock",join(dock)).putString("grid_order",join(grid)).apply();
        packageRevisions=revisions;
        Log.i(TAG,"slots=6 dock="+join(dock)+" grid="+join(grid));
    }
    Tile lookup(String id){
        Tile retired=null;for(Tile tile:all)if(tile.id.equals(id)){if(!tile.retired)return tile;retired=tile;}return retired;
    }
    void clearRetired(){all.removeIf(tile->tile.retired&&!tile.exiting);}
    Tile addInstallPlaceholder(String name,String title,Bitmap icon){
        Tile tile=new Tile("app:"+name,title);tile.packageName=name;tile.installPlaceholder=true;
        if(icon!=null)tile.artwork=new BitmapDrawable(context.getResources(),icon);
        all.add(tile);grid.add(tile);return tile;
    }
    private void fillEmptySlots(){
        dock.removeIf(Tile::isEmpty);
        for(int i=dock.size();i<6;i++)dock.add(lookup("empty:"+i));
    }
    int firstEmptySlot(){for(int i=0;i<dock.size();i++)if(dock.get(i).isEmpty())return i;return -1;}
    private SlotLayout<Tile> layout(){
        ArrayList<Tile> pinned=new ArrayList<>();
        for(Tile t:dock)if(!t.isEmpty())pinned.add(t);
        return new SlotLayout<>(pinned,grid);
    }
    private void apply(SlotLayout<Tile> state){
        dock.clear();
        for(int i=0;i<6;i++)dock.add(state.dock.get(i)==null?lookup("empty:"+i):state.dock.get(i));
        grid.clear();grid.addAll(state.grid);
        String dockOrder=join(dock),gridOrder=join(grid);
        for(String id:prefs.getString("grid_order","").split("\\|")){
            Tile item=lookup(id);if(item!=null&&!dock.contains(item)&&!grid.contains(item))gridOrder+=(gridOrder.isEmpty()?"":"|")+id;
        }
        prefs.edit().putString("dock",dockOrder).putString("grid_order",gridOrder).apply();
        refreshGrid();
        Log.i(TAG,"slots=6 dock="+dockOrder+" grid="+gridOrder);
    }
    boolean unpin(int slot){SlotLayout<Tile> s=layout();if(!s.unpin(slot))return false;apply(s);return true;}
    boolean pin(Tile tile){
        int slot=firstEmptySlot();if(slot<0)return false;
        return moveGridToDock(grid.indexOf(tile),slot);
    }
    boolean moveGridToDock(int from,int to){SlotLayout<Tile> s=layout();if(!s.toDock(from,to))return false;apply(s);return true;}
    boolean moveDockToGrid(int from,int to){SlotLayout<Tile> s=layout();if(!s.toGrid(from,to))return false;apply(s);return true;}
    boolean replaceAt(int index,Tile tile){
        int existing=dock.indexOf(tile);
        if(existing>=0)return moveDock(existing,index);
        return moveGridToDock(grid.indexOf(tile),index);
    }
    boolean moveDock(int a,int b){SlotLayout<Tile> s=layout();if(!s.moveDock(a,b))return false;apply(s);return true;}
    boolean moveGrid(int a,int b){SlotLayout<Tile> s=layout();if(!s.moveGrid(a,b))return false;apply(s);return true;}
    boolean hidden(Tile tile){return prefs.getStringSet("hidden_apps",Collections.emptySet()).contains(tile.id);}
    void setHidden(Tile tile,boolean hide){
        Set<String> ids=new HashSet<>(prefs.getStringSet("hidden_apps",Collections.emptySet()));
        if(hide)ids.add(tile.id);else ids.remove(tile.id);
        prefs.edit().putStringSet("hidden_apps",ids).apply();
        dock.clear();
        for(String id:prefs.getString("dock",DEFAULT_DOCK).split("\\|")){
            Tile item=lookup(id);if(item!=null&&!item.retired&&!hidden(item)&&dock.size()<6)dock.add(item);
        }
        fillEmptySlots();refreshGrid();
    }
    private void refreshGrid(){
        grid.clear();
        HashMap<String,Tile> candidates=new HashMap<>();
        for(Tile item:all)if(!item.isEmpty()&&!item.retired&&!hidden(item)&&!dock.contains(item))candidates.put(item.id,item);
        for(String id:prefs.getString("grid_order","").split("\\|")){
            Tile item=candidates.remove(id);if(item!=null)grid.add(item);
        }
        for(Tile item:all)if(candidates.remove(item.id)!=null)grid.add(item);
    }
    private String join(ArrayList<Tile> tiles){StringBuilder b=new StringBuilder();for(Tile t:tiles){if(t.isEmpty()||t.installPlaceholder)continue;if(b.length()>0)b.append('|');b.append(t.id);}return b.toString();}
}

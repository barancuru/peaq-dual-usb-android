package tr.curu.peaqsender;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.media.*;
import android.os.*;
import android.view.Surface;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.CountDownLatch;

/** ADB-only surface bridge. Creates no virtual displays and captures no phone display. */
public final class WorkspaceBridgeService extends Service {
    private static volatile WorkspaceBridgeService current;
    /** True until onDestroy; a new session must not start before the previous instance is gone. */
    public static boolean isRunning(){return current!=null;}
    public static IBinder activeBridge(){WorkspaceBridgeService service=current;return service!=null && service.active?service.bridge:null;}
    public static final String STOP="tr.curu.peaqsender.STOP_WORKSPACES";
    public static final String STREAM="tr.curu.peaqsender.STREAM_WORKSPACES";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final ImageReader[] readers=new ImageReader[2];
    // 0.79 zero copy: detached SurfaceTextures instead of ImageReaders; the GPU encoder attaches and latches them.
    private final android.graphics.SurfaceTexture[] textures=new android.graphics.SurfaceTexture[2];
    private final android.view.Surface[] textureSurfaces=new android.view.Surface[2];
    private static final int RING=3;
    private final int[][][] ring=new int[2][RING][];
    private final int[] ringNext=new int[2];
    private final java.util.concurrent.atomic.AtomicBoolean[][] ringLock={
        {new java.util.concurrent.atomic.AtomicBoolean(),new java.util.concurrent.atomic.AtomicBoolean(),new java.util.concurrent.atomic.AtomicBoolean()},
        {new java.util.concurrent.atomic.AtomicBoolean(),new java.util.concurrent.atomic.AtomicBoolean(),new java.util.concurrent.atomic.AtomicBoolean()}};
    private final AtomicLong[] frames={new AtomicLong(),new AtomicLong()};
    private volatile boolean active;
    private final AtomicBoolean stopUsb=new AtomicBoolean(false),closing=new AtomicBoolean(false);
    @SuppressWarnings("unchecked") private final AtomicReference<WorkspaceUsbStream.Frame>[] source=new AtomicReference[]{new AtomicReference<>(),new AtomicReference<>()};
    private final Thread[] workers=new Thread[2];
    private final String[] paths=new String[2];
    private HandlerThread imageThread;
    private boolean streamsStarted;
    /** A prepared session waits for the helper and apps without a time limit; stop it with the button or notification. */
    private static final long PROGRESS_INTERVAL_MS=300_000L;
    private long streamStartedAt;
    private final Runnable progress=new Runnable(){
        @Override public void run() {
            if(!active)return;
            long minutes=(SystemClock.elapsedRealtime()-streamStartedAt)/60_000L;
            WorkspaceControlActivity.log("Akış sürüyor: "+minutes+" dk; yüzey kareleri A="+frames[0].get()+", B="+frames[1].get()+"\n");
            main.postDelayed(this,PROGRESS_INTERVAL_MS);
        }
    };
    private volatile IBinder helperLifetime;
    private boolean detachRegistered;
    /** A selected panel disappearing ends the session cleanly; the helper sees ACTIVE=0 and closes its displays. */
    private final BroadcastReceiver detached=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent) {
            if(!UsbManager.ACTION_USB_DEVICE_DETACHED.equals(intent.getAction()))return;
            UsbDevice device=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice.class);
            if(device==null || !active)return;
            String name=device.getDeviceName();
            for(int i=0;i<2;i++)if(name.equals(paths[i])) {
                WorkspaceControlActivity.log((i==0?"A":"B")+" paneli çıkarıldı ("+name+"); oturum güvenli şekilde durduruluyor.\n");
                requestStop();return;
            }
        }
    };
    public static WorkspaceUsbStream.Frame preview(int channel) {
        WorkspaceBridgeService service=current;
        return service!=null && service.active && channel>=0 && channel<2?service.source[channel].get():null;
    }
    private static boolean input(int code,int channel,int action,float x,float y,String text) {
        WorkspaceBridgeService service=current;
        if(service==null || !service.active || service.helperLifetime==null)return false;
        Parcel data=Parcel.obtain(),reply=Parcel.obtain();
        try {
            data.writeInterfaceToken(WorkspaceProtocol.INPUT_DESCRIPTOR);data.writeInt(channel);
            if(code==WorkspaceProtocol.POINTER){data.writeInt(action);data.writeFloat(x);data.writeFloat(y);}
            else if(code==WorkspaceProtocol.KEY)data.writeInt(action);
            else data.writeString(text);
            service.helperLifetime.transact(code,data,reply,0);reply.readException();return reply.readInt()!=0;
        }catch(Exception error){return false;}finally{data.recycle();reply.recycle();}
    }
    private static boolean transact(int code,int channel,java.util.function.Consumer<Parcel> body) {
        WorkspaceBridgeService service=current;
        if(service==null || !service.active || service.helperLifetime==null)return false;
        Parcel data=Parcel.obtain(),reply=Parcel.obtain();
        try {
            data.writeInterfaceToken(WorkspaceProtocol.INPUT_DESCRIPTOR);data.writeInt(channel);body.accept(data);
            service.helperLifetime.transact(code,data,reply,0);reply.readException();return reply.readInt()!=0;
        }catch(Exception error){return false;}finally{data.recycle();reply.recycle();}
    }
    /** KVM: one mouse event at absolute workspace coordinates (0..1919, 0..1079). */
    public static boolean mouse(int channel,int action,float x,float y,int buttons,int actionButton,float vscroll,float hscroll) {
        return transact(WorkspaceProtocol.MOUSE,channel,data->{data.writeInt(action);data.writeFloat(x);data.writeFloat(y);
            data.writeInt(buttons);data.writeInt(actionButton);data.writeFloat(vscroll);data.writeFloat(hscroll);});
    }
    /** KVM: one physical key transition, keeping the source keyboard's device id (its layout) and scan code. */
    public static boolean keyEvent(int channel,android.view.KeyEvent event) {
        return transact(WorkspaceProtocol.KEY_EVENT,channel,data->{data.writeInt(event.getAction());data.writeInt(event.getKeyCode());
            data.writeInt(event.getMetaState());data.writeInt(event.getRepeatCount());data.writeInt(event.getDeviceId());data.writeInt(event.getScanCode());});
    }
    /** 0.62: turn the phone's own panel off (or back on) while streaming. */
    public static boolean phoneScreen(boolean on){return transact(WorkspaceProtocol.PHONE_SCREEN,0,data->data.writeInt(on?1:0));}
    public static boolean pointer(int channel,int action,float x,float y){return input(WorkspaceProtocol.POINTER,channel,action,x,y,null);}
    public static boolean key(int channel,int code){return input(WorkspaceProtocol.KEY,channel,code,0,0,null);}
    public static boolean text(int channel,String value){return input(WorkspaceProtocol.TEXT,channel,0,0,0,value);}
    private final Binder bridge=new Binder(){
        @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException {
            int caller=Binder.getCallingUid();
            if(caller!=2000 && caller!=android.os.Process.myUid())throw new SecurityException("ADB bridge only");
            data.enforceInterface(WorkspaceProtocol.DESCRIPTOR);
            if(code==WorkspaceProtocol.SURFACES) {
                if(!active)throw new IllegalStateException("Workspace session inactive");
                reply.writeNoException();reply.writeInt(2);
                for(int i=0;i<2;i++)(textures[i]!=null?textureSurfaces[i]:readers[i].getSurface()).writeToParcel(reply,0);
                return true;
            }
            if(code==WorkspaceProtocol.DISPLAYS) {
                int first=data.readInt(),second=data.readInt();
                IBinder life=data.readStrongBinder();
                if(life!=null){helperLifetime=life;life.linkToDeath(()->main.post(()->requestStop()),0);}
                main.post(()->WorkspaceControlActivity.displaysReady(first,second));
                // 0.63: the user started mirroring and has not stopped it (e.g. a USB glitch closed the session): resume.
                if(getSharedPreferences(WorkspaceUsbStream.PREFS,MODE_PRIVATE).getBoolean("mirror",false))
                    main.postDelayed(()->{WorkspaceControlActivity.log("Yansıtma kendiliğinden sürdürülüyor.\n");beginStreams();},1500);
                else WorkspaceControlActivity.log("Kendiliğinden sürdürme yok: son komut durdurmaydı.\n");
                reply.writeNoException();return true;
            }
            if(code==WorkspaceProtocol.ACTIVE) {reply.writeNoException();reply.writeInt(active?1:0);return true;}
            if(code==WorkspaceProtocol.CLOSED) {reply.writeNoException();main.post(()->finishStop());return true;}
            return super.onTransact(code,data,reply,flags);
        }
    };
    @Override public IBinder onBind(Intent intent){return bridge;}
    @Override public void onCreate(){super.onCreate();current=this;}
    @Override public int onStartCommand(Intent intent,int flags,int id) {
        if(intent==null || STOP.equals(intent.getAction())){if(intent!=null)wantMirror(false);requestStop();return START_NOT_STICKY;}
        if(STREAM.equals(intent.getAction())){wantMirror(true);beginStreams();return START_NOT_STICKY;}
        if(active)return START_NOT_STICKY;
        try {
            NotificationManager notifications=getSystemService(NotificationManager.class);
            notifications.createNotificationChannel(new NotificationChannel("workspace","PEAQ çalışma alanları",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop=PendingIntent.getService(this,40,new Intent(this,WorkspaceBridgeService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
            Notification notification=new Notification.Builder(this,"workspace").setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("PEAQ bağımsız ekran testi").setContentText("Durdurmak için dokun").setContentIntent(stop).setOngoing(true).build();
            startForeground(40,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
            paths[0]=intent.getStringExtra("first");paths[1]=intent.getStringExtra("second");
            imageThread=new HandlerThread("peaq-workspace-images");imageThread.start();
            boolean zeroCopy=WorkspaceUsbStream.zeroCopyEnabled(this);
            if(zeroCopy) WorkspaceControlActivity.log("Kare yakalama: sıfır kopya (SurfaceTexture → GPU).\n");
            for(int channel=0;channel<2 && zeroCopy;channel++) {
                final int index=channel;
                android.graphics.SurfaceTexture texture=new android.graphics.SurfaceTexture(false); // detached until the encoder attaches
                texture.setDefaultBufferSize(1920,1080);
                texture.setOnFrameAvailableListener(st->{
                    if(!active)return;
                    long sequence=frames[index].incrementAndGet();
                    source[index].set(new WorkspaceUsbStream.Frame(sequence,st,frames[index]));
                },new Handler(imageThread.getLooper()));
                textures[channel]=texture; textureSurfaces[channel]=new android.view.Surface(texture);
            }
            for(int channel=0;channel<2 && !zeroCopy;channel++) {
                final int index=channel;
                readers[channel]=ImageReader.newInstance(1920,1080,PixelFormat.RGBA_8888,3);
                readers[channel].setOnImageAvailableListener(reader->{
                    try(Image image=reader.acquireLatestImage()){
                        if(image==null || !active)return;
                        long sequence=frames[index].incrementAndGet();
                        Image.Plane plane=image.getPlanes()[0];
                        // 0.47: three reusable buffers per channel; the encoder locks the one it reads, so the
                        // writer takes the next free one. No 8 MB allocation and no channel swizzle per frame.
                        // Known, harmless race (checked 0.74): the encoder may lock a slot after it was refilled with a NEWER frame
                        // than the Frame it holds; it then sends newer pixels early and re-encodes once more. The lock rules out
                        // half-written slots, and a slot is only ever refilled with a newer frame, so content never goes back.
                        for(int attempt=0;attempt<RING;attempt++) {
                            int slot=(ringNext[index]+attempt)%RING;
                            java.util.concurrent.atomic.AtomicBoolean lock=ringLock[index][slot];
                            if(!lock.compareAndSet(false,true))continue;
                            try {
                                if(ring[index][slot]==null)ring[index][slot]=new int[image.getWidth()*image.getHeight()];
                                FramePixels.abgrInto(plane.getBuffer(),image.getWidth(),image.getHeight(),plane.getRowStride(),plane.getPixelStride(),ring[index][slot]);
                            } finally {lock.set(false);}
                            ringNext[index]=(slot+1)%RING;
                            source[index].set(new WorkspaceUsbStream.Frame(sequence,ring[index][slot],lock));
                            break;
                        }
                    }catch(Exception error){if(active){WorkspaceControlActivity.log("Yüzey okunamadı: "+error.getClass().getSimpleName()+"\n");main.post(()->requestStop());}}
                },new Handler(imageThread.getLooper()));
            }
            active=true;
            registerReceiver(detached,new IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED),Context.RECEIVER_NOT_EXPORTED);detachRegistered=true;
            WorkspaceControlActivity.log("Yüzeyler hazır; yetkili ADB ekran köprüsü bekleniyor.\n");
            main.postDelayed(()->WorkspaceControlActivity.log("Bağımsız yüzey kareleri: A="+frames[0].get()+", B="+frames[1].get()+"\n"),8000);
        } catch(Exception error){WorkspaceControlActivity.log("Köprü hazırlanamadı: "+error.getClass().getSimpleName()+"\n");requestStop();}
        return START_NOT_STICKY;
    }
    /** Remembers whether the user wants mirroring, so a session re-prepared after a replug resumes it (0.63). */
    private void wantMirror(boolean on){getSharedPreferences(WorkspaceUsbStream.PREFS,MODE_PRIVATE).edit().putBoolean("mirror",on).apply();}
    private void beginStreams() {
        if(!active || streamsStarted)return;
        if(paths[0]==null || paths[1]==null || paths[0].equals(paths[1])){WorkspaceControlActivity.log("İki ayrı USB hedefi seçilmedi.\n");return;}
        streamsStarted=true;
        // Streaming has no time limit; it ends on stop, detach, helper death or a channel ending.
        streamStartedAt=SystemClock.elapsedRealtime();
        main.postDelayed(progress,PROGRESS_INTERVAL_MS);
        CountDownLatch configured=new CountDownLatch(2);
        for(int id=0;id<2;id++) {
            final int channel=id;
            workers[id]=new Thread(()->{
                boolean success=WorkspaceUsbStream.run(this,channel,paths[channel],source[channel],configured,stopUsb::get,
                    message->WorkspaceControlActivity.log((channel==0?"A: ":"B: ")+message));
                if(!success)stopUsb.set(true);
                // Without a session timeout, any channel ending must close the whole session.
                main.post(()->{if(active)WorkspaceControlActivity.log((channel==0?"A":"B")+" kanalı bitti; oturum kapatılıyor.\n");requestStop();});
            },"peaq-workspace-usb-"+id);
            workers[id].start();
        }
    }
    private void requestStop(){active=false;stopUsb.set(true);main.postDelayed(this::finishStop,1500);}
    private void finishStop() {
        if(!closing.compareAndSet(false,true))return;active=false;stopUsb.set(true);
        new Thread(()->{
            for(Thread worker:workers)if(worker!=null)try{worker.join();}catch(InterruptedException error){Thread.currentThread().interrupt();}
            main.post(()->{closeReaders();stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();WorkspaceControlActivity.sessionClosed();});
        },"peaq-workspace-close").start();
    }
    private void closeReaders(){
        for(int i=0;i<2;i++)if(readers[i]!=null){readers[i].setOnImageAvailableListener(null,null);readers[i].close();readers[i]=null;source[i].set(null);}
        for(int i=0;i<2;i++)if(textures[i]!=null){textures[i].setOnFrameAvailableListener(null);textureSurfaces[i].release();textures[i].release();textures[i]=null;textureSurfaces[i]=null;source[i].set(null);}
        if(imageThread!=null){imageThread.quitSafely();imageThread=null;}
        for(int[][] channel:ring)java.util.Arrays.fill(channel,null); // 0.67: free the 3x8 MB frame buffers per panel
    }
    @Override public void onDestroy(){active=false;stopUsb.set(true);
        if(detachRegistered){try{unregisterReceiver(detached);}catch(IllegalArgumentException ignored){}detachRegistered=false;}if(current==this)current=null;main.removeCallbacksAndMessages(null);closeReaders();super.onDestroy();}
}

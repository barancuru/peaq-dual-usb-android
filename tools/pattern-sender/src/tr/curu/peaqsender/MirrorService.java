package tr.curu.peaqsender;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.hardware.display.*;
import android.hardware.usb.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.view.WindowManager;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.atomic.*;
import java.util.function.BooleanSupplier;

/** Consent-bound, memory-only live mirror. One token/display; no persistent frames or audio. */
public final class MirrorService extends Service {
    public static final String STOP="tr.curu.peaqsender.STOP_MIRROR";
    private final Handler main=new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled=new AtomicBoolean(false);
    private final AtomicReference<Snapshot> latest=new AtomicReference<>();
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private HandlerThread images;
    private boolean running,resourcesClosed;
    private long captureAt;
    private final AtomicLong captured=new AtomicLong();
    private long encodedCount,encodeNanos,maxEncodeNanos;
    private StreamPlan plan;
    private boolean solo;
    private final Object encodeLock=new Object();
    private final TileEncoder[] encoders=new TileEncoder[2];
    private byte[] originalTables;
    private boolean quality;
    private boolean fineMirror;
    private TileEncoder legacyEncoder;
    private boolean comparison;
    private int captureWidth=1920,captureHeight=1080;
    private static final class Snapshot {
        final long sequence;
        final int[] rgb;final byte[][] encoded=new byte[2][];
        Snapshot(int[] value,long id){rgb=value;sequence=id;}
    }
    @Override public IBinder onBind(Intent intent){return null;}
    @Override public int onStartCommand(Intent intent,int flags,int startId) {
        if(intent==null){stopSelf();return START_NOT_STICKY;}
        if(STOP.equals(intent.getAction())){cancelled.set(true);if(!running)stopSelf();return START_NOT_STICKY;}
        if(running)return START_NOT_STICKY;
        running=true;
        try {
            plan=StreamPlan.of(intent.getIntExtra("fps",2));
            solo=intent.getBooleanExtra("solo",false);
            if(solo && plan.fps!=60)throw new IOException("Tek panel ölçümü yalnızca 60 hedefinde desteklenir");
            NotificationManager notifications=getSystemService(NotificationManager.class);
            notifications.createNotificationChannel(new NotificationChannel("mirror","PEAQ yansıtma",NotificationManager.IMPORTANCE_LOW));
            PendingIntent stop=PendingIntent.getService(this,8,new Intent(this,MirrorService.class).setAction(STOP),PendingIntent.FLAG_IMMUTABLE);
            Notification notice=new Notification.Builder(this,"mirror").setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle(solo?"PEAQ: tek panel hız testi":"PEAQ: ekran iki panele yansıtılıyor").setContentText(plan.seconds+" saniyelik test • durdurmak için dokun")
                .setContentIntent(stop).addAction(new Notification.Action.Builder(null,"Durdur",stop).build()).setOngoing(true).build();
            startForeground(9,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            Intent consent=intent.getParcelableExtra("consent",Intent.class);
            if(consent==null || intent.getIntExtra("result",0)!=Activity.RESULT_OK)throw new IOException("Paylaşım izni yok");
            originalTables=asset("video-tables.bin",138,"a2460869e9c72f2f36b34a2788d10eb02caf8828b6234923ccd074017ce3472d");
            byte[] huffman=asset("video-huffman.bin",432,"75acdf4dd6bc748d4835d6b231939c3cc9f1e4510d565abfd4df6495057dff3f");
            quality=intent.getBooleanExtra("quality",false);
            fineMirror=!quality && intent.getBooleanExtra("fine",false);
            legacyEncoder=new TileEncoder(originalTables,huffman);
            encoders[0]=fineMirror?new TileEncoder(JpegProfiles.fineTables(),huffman):legacyEncoder;
            encoders[1]=quality?new TileEncoder(JpegProfiles.fineTables(),huffman):encoders[0];
            comparison=quality || intent.getBooleanExtra("compare",false);
            if(fineMirror && comparison)throw new IOException("Yüksek kaliteli tam görüntü modu kırpma testiyle birleştirilemez");
            if(plan.fps==60 && (!fineMirror || comparison))throw new IOException("60 hedefi yalnızca yüksek kaliteli tam görüntü testinde desteklenir");
            if(comparison) {
                Rect bounds=getSystemService(WindowManager.class).getMaximumWindowMetrics().getBounds();
                captureWidth=bounds.width();captureHeight=bounds.height();
                if((long)captureWidth*captureHeight>3840L*2160)throw new IOException("Kaynak boyutu çok büyük");
            }
            projection=getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK,consent);
            projection.registerCallback(new MediaProjection.Callback(){
                @Override public void onStop(){cancelled.set(true);}
                @Override public void onCapturedContentResize(int width,int height){
                    CaptureActivity.report("Paylaşılan kaynak: "+width+"×"+height+"; panel: 1920×1080.\n");
                    if(comparison && (width!=captureWidth || height!=captureHeight)) {
                        CaptureActivity.report("Kaynak boyutu değişti; 1:1 karşılaştırması durduruldu.\n");cancelled.set(true);
                    }
                }
            },main);
            images=new HandlerThread("peaq-images");images.start();
            reader=ImageReader.newInstance(captureWidth,captureHeight,PixelFormat.RGBA_8888,3);
            reader.setOnImageAvailableListener(source->{
                try(Image image=source.acquireLatestImage()) {
                    if(image==null || cancelled.get())return;
                    long now=SystemClock.elapsedRealtime();
                    if(now-captureAt<plan.captureIntervalMillis)return;
                    Image.Plane plane=image.getPlanes()[0];
                    int[] rgb=FramePixels.rgba(plane.getBuffer(),image.getWidth(),image.getHeight(),plane.getRowStride(),plane.getPixelStride());
                    latest.set(new Snapshot(rgb,captured.incrementAndGet()));captureAt=now;
                } catch(Exception error) {
                    if(!cancelled.get()){CaptureActivity.report("Görüntü alma durdu: "+error.getClass().getSimpleName()+"\n");cancelled.set(true);}
                }
            },new Handler(images.getLooper()));
            display=projection.createVirtualDisplay("PEAQ-live",captureWidth,captureHeight,getResources().getConfiguration().densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,reader.getSurface(),null,main);
            main.postDelayed(()->cancelled.set(true),(plan.seconds+8)*1000L);
            String first=intent.getStringExtra("first"),second=intent.getStringExtra("second");
            new Thread(()->stream(first,second),"peaq-live-coordinator").start();
            CaptureActivity.report("Paylaşım başladı; ilk görüntü bekleniyor.\n");
        } catch(Exception error) {
            CaptureActivity.report("Yansıtma başlamadı: "+error.getClass().getSimpleName()+"\n");cancelled.set(true);closeCapture();stopSelf();
        }
        return START_NOT_STICKY;
    }
    private byte[] asset(String name,int length,String expected)throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(InputStream input=getAssets().open(name)) {
            byte[] block=new byte[1024];int n;
            while((n=input.read(block))!=-1){out.write(block,0,n);if(out.size()>length)throw new IOException("Profile length");}
        }
        byte[] value=out.toByteArray();StringBuilder hash=new StringBuilder();
        for(byte item:MessageDigest.getInstance("SHA-256").digest(value))hash.append(String.format(java.util.Locale.ROOT,"%02x",item&255));
        if(value.length!=length || !expected.equals(hash.toString()))throw new IOException("Profile hash");
        return value;
    }
    private void stream(String first,String second) {
        UsbDeviceConnection[] connections=new UsbDeviceConnection[2];
        UsbInterface[] claimed=new UsbInterface[2];UsbEndpoint[] endpoints=new UsbEndpoint[2];
        boolean[] restoreFine=new boolean[2];
        AtomicReference<byte[]> baselineFrame=new AtomicReference<>();
        AtomicReference<Snapshot> lastSource=new AtomicReference<>();
        boolean completed=false;
        FrameDelivery[] delivery={new FrameDelivery(),new FrameDelivery()};
        try {
            if(first==null || first.equals(second))throw new IOException("İki ayrı bağlantı gerekli");
            UsbManager usb=getSystemService(UsbManager.class);String[] paths={first,second};
            for(int id=0;id<(solo?1:2);id++) {
                UsbDevice device=usb.getDeviceList().get(paths[id]);
                if(device==null || device.getVendorId()!=0x34c7 || device.getProductId()!=0x2114
                    || device.getInterfaceCount()!=1 || !usb.hasPermission(device))throw new IOException("USB bağlantısı/izni değişti");
                UsbInterface face=device.getInterface(0);
                if(face.getId()!=0 || face.getEndpointCount()!=1)throw new IOException("USB arayüzü değişti");
                endpoints[id]=face.getEndpoint(0);
                if(endpoints[id].getAddress()!=1 || endpoints[id].getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK)throw new IOException("USB uç noktası değişti");
                connections[id]=usb.openDevice(device);
                if(connections[id]==null || !connections[id].claimInterface(face,false))throw new IOException("USB açılamadı");
                claimed[id]=face;
            }
            {
                for(int id=0;id<(solo?1:2);id++) {
                    final UsbDeviceConnection active=connections[id];
                    EdidProbe.Report mode=EdidProbe.read((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),0);
                    if(!mode.fullHdDetailedTiming)throw new IOException("Full-HD modu doğrulanmadı");
                    boolean useFine=fineMirror || (quality && id==1);
                    if(useFine)restoreFine[id]=true; // Restore even if setup fails partway through.
                    VideoSetup.applyTables((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),
                        useFine?JpegProfiles.fineTables():originalTables,cancelled::get);
                }
                if(fineMirror)CaptureActivity.report(solo?"Yalnız A yüksek kaliteyle güncelleniyor; B'ye aktarım yok.\n":"İki panel de yüksek kalite; görüntünün tamamı sığdırılıyor.\n");
                else if(quality)CaptureActivity.report("A mevcut tablolar; B daha ince tablolar. İki panel de 1:1 merkez görüntü.\n");
            }
            long waitUntil=SystemClock.elapsedRealtime()+5000;
            while(latest.get()==null && !cancelled.get() && SystemClock.elapsedRealtime()<waitUntil)Thread.sleep(20);
            if(latest.get()==null || cancelled.get())throw new IOException("İlk görüntü alınamadı veya paylaşım durdu");
            CaptureActivity.report((solo?"Tek panel ölçümü: hedef ":"İki panele canlı yansıtma: hedef ")+plan.fps+" kare/saniye, "+plan.seconds+" saniye.\n");
            if(plan.fps==60) {
                streamAsync(connections,endpoints,lastSource);
                completed=true;
            } else {
            long started=SystemClock.elapsedRealtime();
            DualStreamRunner.Stats[] stats=DualStreamRunner.run((channel,index,stop)->{
                Snapshot frame=latest.get();
                delivery[channel].select(frame.sequence);
                synchronized(encodeLock) {
                    if(stop.getAsBoolean())throw new IOException("Paylaşım durdu");
                    if(fineMirror)lastSource.set(frame);
                    int slot=comparison?channel:0;
                    if(frame.encoded[slot]==null) {
                        int[] rgb=!comparison?frame.rgb:channel==0 && !quality
                            ?FrameMapping.fit(frame.rgb,captureWidth,captureHeight,1920,1080)
                            :FrameMapping.crop(frame.rgb,captureWidth,captureHeight,1920,1080);
                        long began=System.nanoTime();
                        frame.encoded[slot]=encoders[quality?channel:0].encode(rgb,1920,1080,stop);
                        long duration=System.nanoTime()-began;encodedCount++;encodeNanos+=duration;maxEncodeNanos=Math.max(maxEncodeNanos,duration);
                    }
                    if(quality && channel==0)baselineFrame.set(frame.encoded[slot]);
                    return frame.encoded[slot];
                }
            },(d,o,n,t)->transfer(connections[0],endpoints[0],d,o,n,t,delivery[0]),
              (d,o,n,t)->transfer(connections[1],endpoints[1],d,o,n,t,delivery[1]),plan.frames,plan.periodMillis,plan.budgetMillis,cancelled::get);
            completed=true;
            for(int id=0;id<2;id++)CaptureActivity.report((id==0?"A":"B")+": "+stats[id].frames+" kare, "+stats[id].bytes
                +" bayt, "+stats[id].calls+" çağrı; en uzun kare "+stats[id].maxFrameNanos/1_000_000+" ms.\n");
            for(int id=0;id<2;id++)CaptureActivity.report((id==0?"A":"B")+" yeni kaynak: "+delivery[id].unique
                +"; USB ort/en uzun: "+stats[id].totalTransferNanos/stats[id].frames/1_000_000+"/"+stats[id].maxTransferNanos/1_000_000+" ms.\n");
            CaptureActivity.report("Kodlanan görüntü: "+encodedCount+"; kodlama ort/en uzun: "+encodeNanos/Math.max(1,encodedCount)/1_000_000+"/"+maxEncodeNanos/1_000_000+" ms.\n");
            CaptureActivity.report("Canlı test tamamlandı: "+(SystemClock.elapsedRealtime()-started)+" ms; alınan görüntü: "+captured.get()+"\n");
            }
        } catch(Exception error) {CaptureActivity.report("Canlı test durdu: "+error.getMessage()+"\n");}
        finally {
            cancelled.set(true);
            if(fineMirror && completed) {
                java.util.Arrays.fill(restoreFine,false);
                CaptureActivity.report(solo?"A'nın yüksek kalite ayarı korundu; B'ye dokunulmadı.\n":"İki panelin yüksek kalite ayarı korundu.\n");
            }
            final long cleanupDeadline=System.nanoTime()+2_000_000_000L;
            if(fineMirror && !completed && lastSource.get()!=null) {
                try {
                    baselineFrame.set(legacyEncoder.encode(lastSource.get().rgb,1920,1080,()->System.nanoTime()>=cleanupDeadline));
                } catch(Exception error) {CaptureActivity.report("Son görüntü eski kaliteyle hazırlanamadı.\n");}
            }
            for(int id=0;id<2;id++)if(restoreFine[id] && connections[id]!=null) {
                try {
                    final UsbDeviceConnection active=connections[id];
                    VideoSetup.applyTables((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),originalTables,()->false);
                    byte[] baseline=baselineFrame.get();
                    if(baseline!=null) {
                        final UsbEndpoint endpoint=endpoints[id];
                        BulkWriter.send(baseline,(d,o,n,ms)->active.bulkTransfer(endpoint,d,o,n,ms),()->System.nanoTime()>=cleanupDeadline);
                    }
                    CaptureActivity.report((id==0?"A":"B")+" önceki kodlama tabloları geri yüklendi.\n");
                } catch(Exception error) {CaptureActivity.report((id==0?"A":"B")+" geri yüklenemedi; yeni testten önce başlatma gerekli.\n");}
            }
            for(int id=0;id<2;id++)if(connections[id]!=null){if(claimed[id]!=null)connections[id].releaseInterface(claimed[id]);connections[id].close();}
            main.post(()->{closeCapture();CaptureActivity.report("USB ve ekran paylaşımı kapatıldı.\n");stopForeground(STOP_FOREGROUND_REMOVE);stopSelf();});
        }
    }
    private void streamAsync(UsbDeviceConnection[] connections,UsbEndpoint[] endpoints,AtomicReference<Snapshot> lastSource)throws IOException {
        BulkWriter.Sink second=solo?null:(d,o,n,t)->connections[1].bulkTransfer(endpoints[1],d,o,n,t);
        LiveStreamRunner.Result result=LiveStreamRunner.run((after,stop)->{
            Snapshot source=latest.get();
            if(source==null || source.sequence<=after)return null;
            lastSource.set(source);
            return new LiveStreamRunner.Packet(source.sequence,encoders[0].encode(source.rgb,1920,1080,stop));
        },(d,o,n,t)->connections[0].bulkTransfer(endpoints[0],d,o,n,t),
          second,plan.fps,plan.seconds,cancelled::get);
        for(int id=0;id<(solo?1:2);id++) {
            LiveStreamRunner.Channel stats=result.channels[id];
            String fps=String.format(java.util.Locale.ROOT,"%.1f",stats.frames*1_000_000_000.0/result.elapsedNanos);
            CaptureActivity.report((id==0?"A":"B")+": "+stats.frames+" yeni kare, gerçek hız "+fps+" kare/sn; "+stats.bytes+" bayt, "+stats.calls+" çağrı.\n");
            CaptureActivity.report((id==0?"A":"B")+" USB ort/en uzun: "+stats.usbNanos/stats.frames/1_000_000+"/"+stats.maxUsbNanos/1_000_000
                +" ms; gönderilmeyen kodlanmış kare: "+(result.encoded-stats.frames)+"\n");
        }
        if(solo)CaptureActivity.report("B: USB bağlantısı açılmadı; yeni kare gönderilmedi.\n");
        CaptureActivity.report("Kodlama: "+result.encoded+" kare; ort/en uzun "+result.encodeNanos/Math.max(1,result.encoded)/1_000_000
            +"/"+result.maxEncodeNanos/1_000_000+" ms; süre: "+result.elapsedNanos/1_000_000+" ms; alınan görüntü: "+captured.get()+"\n");
    }
    private static int transfer(UsbDeviceConnection connection,UsbEndpoint endpoint,byte[] data,int offset,int length,int timeout,FrameDelivery delivery) {
        int returned=connection.bulkTransfer(endpoint,data,offset,length,timeout);
        if(returned>0 && returned<=length && offset+returned==data.length)delivery.complete();
        return returned;
    }
    private void closeCapture() {
        if(resourcesClosed)return;resourcesClosed=true;cancelled.set(true);
        main.removeCallbacksAndMessages(null);
        if(display!=null){display.release();display=null;}
        if(projection!=null){projection.stop();projection=null;}
        if(reader!=null){reader.close();reader=null;}
        if(images!=null){images.quitSafely();images=null;}
        latest.set(null);
    }
    @Override public void onDestroy(){cancelled.set(true);closeCapture();super.onDestroy();}
}

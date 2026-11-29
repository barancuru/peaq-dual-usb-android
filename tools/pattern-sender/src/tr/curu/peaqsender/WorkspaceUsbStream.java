package tr.curu.peaqsender;

import android.content.Context;
import android.hardware.usb.*;
import android.os.SystemClock;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** One independent virtual-display source to one selected USB attachment. Full frames; optional experimental sparse mode (0.50). */
public final class WorkspaceUsbStream {
    /** Streams run until stopped (button, notification, detach, helper death or a USB failure). */
    static final boolean FINE_QUALITY=true;
    /** 0.47: frames arrive as raw 0xAABBGGRR from a pooled ring (WorkspaceBridgeService); no per-frame swizzle/alloc. */
    static final boolean ABGR_FRAMES=true;
    /** Encodes while holding the frame buffer's lock so the image thread cannot refill it; null if it is being filled. */
    static byte[] encodeLocked(TileEncoder encoder,Frame frame,int channel,int[] composed,java.util.function.BooleanSupplier stop)
            throws IOException {
        if(frame.texture!=null)throw new IOException("Sıfır kopya yalnız seyrek kipte");
        if(frame.lock!=null && !frame.lock.compareAndSet(false,true))return null;
        try {return encoder.encode(WorkspaceCursor.compose(channel,frame.rgb,composed),1920,1080,stop);}
        finally {if(frame.lock!=null)frame.lock.set(false);}
    }
    // per panel: half the cores each (S24+: 10 → 5), so two panels use every core while the display pipeline still runs (0.47)
    /**
     * 0.50 experimental sparse mode, OFF by default; enabled per launch with
     * {@code am start -n tr.curu.peaqsender/.WorkspaceControlActivity --ez sparse true}. One thread encodes then sends
     * each frame exactly once in order (no dropped or repeated packets, which would desynchronise the panel buffers).
     */
    static final String PREFS="peaq";
    static boolean sparseEnabled(Context context){return context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("sparse",true);} // 0.59: default on (hybrid)
    /** 0.79: panels draw into SurfaceTextures read by the GPU (no CPU frame copy). Needs GPU and sparse mode; 'zerocopy' pref. */
    static boolean zeroCopyEnabled(Context context){return gpuEnabled(context) && sparseEnabled(context)
        && context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("zerocopy",true);}
    static boolean gpuEnabled(Context context){return context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("gpu",true);} // 0.59: default on; CPU if the self-test fails
    /** 0.54: GPU backend if enabled and the first real frame encodes byte-identically on GPU and CPU; else null (CPU). */
    static GpuTiles startGpu(Context context,byte[] quant,byte[] coarse,byte[] huffman,Frame frame,int channel,int[] composed,Consumer<String> log) {
        GpuTiles gpu=null;
        try {
            java.io.InputStream in=context.getAssets().open("tile_encode.comp");
            String source;try{source=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);}finally{in.close();}
            TileEncoder cpu=new TileEncoder(quant,huffman,ENCODE_THREADS);cpu.budgeted=FINE_QUALITY;cpu.abgr=ABGR_FRAMES;
            TileEncoder probe=new TileEncoder(quant,huffman,1);probe.budgeted=FINE_QUALITY;probe.abgr=ABGR_FRAMES;
            if(coarse!=null){probe.setCoarseTables(coarse);cpu.setCoarseTables(coarse);} // GPU gets both table sets
            gpu=new GpuTiles(source,probe.backendTables(),1920,1080,
                context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("gpuprofile",false));probe.backend=gpu;
            int[] captured=null;
            if(frame.texture!=null) { // 0.79: take the real captured frame back once so the self-test runs on it
                gpu.attach(frame.texture,frame.produced);
                int tiles=(1920/32)*(1080/8); captured=new int[1920*1080];
                gpu.encode(null,true,new int[tiles],new int[tiles],new byte[tiles][]);
                gpu.readFrame(captured);
            }
            if(frame.lock!=null)while(!frame.lock.compareAndSet(false,true))Thread.sleep(1);
            byte[] a,b;long began=System.nanoTime(),gpuNanos;
            try {
                int[] pixels=captured!=null?captured:WorkspaceCursor.compose(channel,frame.rgb,composed);
                b=probe.encode(pixels,1920,1080,()->false);gpuNanos=System.nanoTime()-began;
                a=cpu.encode(pixels,1920,1080,()->false);
                String backendCheck=checkBackendPixels(gpu,pixels);
                if(backendCheck!=null){log.accept("Kodlayıcı: CPU (GPU öz-testi başarısız: "+backendCheck+").\n");gpu.close();cpu.close();probe.close();return noZeroCopy(context,frame,log);}
            } finally {if(frame.lock!=null)frame.lock.set(false);}
            cpu.close();probe.close();
            if(!java.util.Arrays.equals(a,b)){log.accept("Kodlayıcı: CPU (GPU öz-testi başarısız: baytlar farklı).\n");gpu.close();return noZeroCopy(context,frame,log);}
            log.accept(String.format(java.util.Locale.ROOT,"Kodlayıcı: GPU%s (öz-test geçti, ilk tam kare %.0f ms).\n",frame.texture!=null?", sıfır kopya":"",gpuNanos/1e6));
            return gpu;
        } catch(Throwable error) {
            log.accept("Kodlayıcı: CPU (GPU açılamadı: "+error.getMessage()+").\n");
            if(gpu!=null)gpu.close();
            return noZeroCopy(context,frame,log);
        }
    }
    /**
     * 0.78 self-test of the pixels kept on the GPU: readTile returns the uploaded pixels, and reencode with every tile
     * forced fine gives the same scans as the plain fine encode of that frame. Null = passed.
     */
    static String checkBackendPixels(GpuTiles gpu,int[] pixels) throws IOException {
        int tiles=(1920/32)*(1080/8); int[] zero=new int[tiles],sizes=new int[tiles],sizes2=new int[tiles]; byte[][] scans=new byte[tiles][],scans2=new byte[tiles][];
        gpu.encode(pixels,true,zero,sizes,scans);
        int[] tile=new int[256];
        for(int t:new int[]{0,tiles/2+17,tiles-1}) {
            gpu.readTile(t,tile); int x=t%60,y=t/60;
            for(int r=0;r<8;r++) for(int i=0;i<32;i++) if(tile[r*32+i]!=pixels[(y*8+r)*1920+x*32+i]) return "karo pikselleri farklı ("+t+")";
        }
        int[] all=new int[tiles]; java.util.Arrays.fill(all,2);
        gpu.reencode(all,sizes2,scans2);
        for(int t=0;t<tiles;t++) {
            if(sizes2[t]!=sizes[t]) return "yeniden kodlama boyutu farklı ("+t+")";
            if(sizes[t]>=0 && !java.util.Arrays.equals(scans[t],scans2[t])) return "yeniden kodlama baytları farklı ("+t+")";
        }
        return null;
    }
    /** Zero-copy frames have no CPU pixels: without the GPU the session cannot run, so the pref is turned off. */
    private static GpuTiles noZeroCopy(Context context,Frame frame,Consumer<String> log) {
        if(frame.texture!=null) {
            context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean("zerocopy",false).apply();
            log.accept("Sıfır kopya kapatıldı (GPU yok). Oturumu yeniden hazırla: kareler işlemci yoluyla alınacak.\n");
        }
        return null;
    }
    static final int SPARSE_REFRESH=8, SPARSE_REFRESH_IDLE=32, VIDEO_FPS=24;
    static byte[] encodeSparseLocked(TileEncoder encoder,Frame frame,int channel,int[] composed,int parity,int refresh,
            java.util.function.BooleanSupplier stop) throws IOException {
        return encodeSparseLocked(encoder,frame,channel,composed,parity,refresh,stop,false);
    }
    static byte[] encodeSparseLocked(TileEncoder encoder,Frame frame,int channel,int[] composed,int parity,int refresh,
            java.util.function.BooleanSupplier stop,boolean unchanged) throws IOException {
        if(unchanged)return encoder.encodeSparse(null,1920,1080,parity,refresh,stop,true); // keep-alive: no pixels read (0.60)
        if(frame.texture!=null)return encoder.encodeSparseFromBackend(1920,1080,parity,refresh,stop); // 0.79 zero copy
        if(frame.lock!=null && !frame.lock.compareAndSet(false,true))return null;
        try {return encoder.encodeSparse(WorkspaceCursor.compose(channel,frame.rgb,composed),1920,1080,parity,refresh,stop);}
        finally {if(frame.lock!=null)frame.lock.set(false);}
    }
    /** Battery temperature in 0.1 °C (sticky broadcast, no receiver kept); 0 = unknown. */
    static int batteryTenths(Context context) {
        android.content.Intent battery=context.registerReceiver(null,new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
        return battery==null?0:battery.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE,0);
    }
    private static void streamSparse(Context context,TileEncoder encoder,java.util.concurrent.atomic.AtomicReference<Frame> source,int channel,
            int[] composed,Frame initial,byte[] initialBytes,BulkWriter.Sink sink,java.util.function.BooleanSupplier stopped,
            java.util.function.Consumer<String> log) throws IOException, InterruptedException {
        // 0.51: encoder and USB writer overlap. Packets pass through a bounded FIFO, so each one is sent exactly once
        // and in order (the panel buffer bookkeeping in TileEncoder assumes that); a stop drops nothing half-sent.
        final java.util.concurrent.ArrayBlockingQueue<byte[]> queue=new java.util.concurrent.ArrayBlockingQueue<>(2);
        final java.util.concurrent.atomic.AtomicReference<Throwable> failure=new java.util.concurrent.atomic.AtomicReference<>();
        final long[] stats=new long[3]; // packets, records, bytes (whole session)
        final long[] window={System.nanoTime(),0,0,0,0,0,0}; // start, packets, bytes, records, encode ns, full frames, upgraded mark
        queue.put(initialBytes);
        Thread encoderThread=new Thread(()->{
            try {
                int parity=1; long lastSequence=initial.sequence,lastCursor=WorkspaceCursor.version(channel),lastSend=System.nanoTime(),next=lastSend;
                int fps=LIVE_FPS; long thermalCheck=0;
                while(!stopped.getAsBoolean() && failure.get()==null) {
                    long now=System.nanoTime();
                    if(now-thermalCheck>=5_000_000_000L) {
                        thermalCheck=now;
                        int tenths=batteryTenths(context);
                        int capped=LiveStreamRunner.thermalFps(tenths,fps,LIVE_FPS);
                        if(capped!=fps){fps=capped;log.accept(String.format(java.util.Locale.ROOT,"Isı %.1f °C: yeni kare sınırı %d/sn.\n",tenths/10.0,fps));}
                    }
                    if(now<next){Thread.sleep(1);continue;}
                    Frame frame=source.get(); long cursor=WorkspaceCursor.version(channel);
                    boolean fresh=frame!=null && (frame.sequence!=lastSequence || cursor!=lastCursor);
                    if(!fresh && now-lastSend<LiveStreamRunner.KEEPALIVE_NANOS){Thread.sleep(1);continue;}
                    if(frame==null)frame=initial;
                    long began=System.nanoTime();
                    byte[] packet;
                    try {packet=encodeSparseLocked(encoder,frame,channel,composed,parity,fresh?SPARSE_REFRESH:SPARSE_REFRESH_IDLE,stopped,!fresh);}
                    catch(IOException error){if(stopped.getAsBoolean())break;throw error;}
                    if(packet==null){Thread.sleep(1);continue;} // buffer being refilled: retry with the newer frame
                    window[4]+=System.nanoTime()-began; window[3]+=encoder.lastSparseTiles; stats[1]+=encoder.lastSparseTiles; if(encoder.lastSparseFull)window[5]++;
                    lastSequence=frame.sequence;lastCursor=cursor;
                    while(!queue.offer(packet,50,java.util.concurrent.TimeUnit.MILLISECONDS))
                        if(stopped.getAsBoolean() || failure.get()!=null) return;
                    parity^=1; lastSend=System.nanoTime();
                    // 0.72: a complete frame from the hybrid means most of the panel moves (full-screen video): cap at VIDEO_FPS
                    next=now+1_000_000_000L/(encoder.lastSparseFull?Math.min(fps,VIDEO_FPS):fps);
                }
            } catch(Throwable error){failure.compareAndSet(null,error);}
        },"peaq-sparse-encode");
        encoderThread.start();
        try {
            while(failure.get()==null) {
                byte[] packet=queue.poll(50,java.util.concurrent.TimeUnit.MILLISECONDS);
                if(packet==null){if(stopped.getAsBoolean() || !encoderThread.isAlive())break;continue;}
                BulkWriter.send(packet,sink,()->false,65536); // whole frames only: a cut frame would desync the buffers
                stats[0]++; stats[2]+=packet.length; window[1]++; window[2]+=packet.length;
                long now=System.nanoTime();
                if(now-window[0]>=10_000_000_000L) {
                    double secs=(now-window[0])/1e9;
                    log.accept(String.format(java.util.Locale.ROOT,"Seyrek ölçüm: %.1f paket/sn (%d tam, %d inceye dönen karo), paket başına %d karo, %.0f KB/sn, kodlama ort %.0f ms.\n",
                        window[1]/secs,window[5],encoder.upgradedTiles-window[6],window[3]/Math.max(1,window[1]),window[2]/1024.0/secs,window[4]/1e6/Math.max(1,window[1])));
                    if(encoder.backend instanceof GpuTiles && ((GpuTiles)encoder.backend).profileLine!=null){log.accept(((GpuTiles)encoder.backend).profileLine+".\n");((GpuTiles)encoder.backend).profileLine=null;}
                    window[0]=now;window[1]=window[2]=window[3]=window[4]=window[5]=0;window[6]=encoder.upgradedTiles;
                }
            }
        } catch(IOException error){failure.compareAndSet(null,error);}
        finally {encoderThread.join(3000);}
        Throwable error=failure.get();
        if(error instanceof IOException)throw (IOException)error;
        if(error!=null)throw new IOException("Seyrek kodlayıcı hatası",error);
        log.accept("Durduruldu (seyrek): "+stats[0]+" paket, "+stats[1]+" karo, "+stats[2]+" bayt, son kare tam.\n");
    }
    static final int ENCODE_THREADS=Math.max(2,Math.min(4,Runtime.getRuntime().availableProcessors()/2)); // 0.48: 4 (0.47: 5 → thermal limit)
    static final int LIVE_FPS=30; // new-frame cap (was 10 until 0.43); keep-alive stays 10/s in LiveStreamRunner
    public static final class Frame {
        public final long sequence;public final int[] rgb;
        /** Held by the writer while filling and by the encoder while reading; null = not pooled (always safe). */
        public final java.util.concurrent.atomic.AtomicBoolean lock;
        public Frame(long id,int[] value){this(id,value,null);}
        public Frame(long id,int[] value,java.util.concurrent.atomic.AtomicBoolean guard){sequence=id;rgb=value;lock=guard;texture=null;produced=null;}
        /** 0.79 zero copy: no CPU pixels; the GPU latches {@code source} (frames counted in {@code frames}). */
        public final android.graphics.SurfaceTexture texture; public final java.util.concurrent.atomic.AtomicLong produced;
        public Frame(long id,android.graphics.SurfaceTexture source,java.util.concurrent.atomic.AtomicLong frames){sequence=id;rgb=null;lock=null;texture=source;produced=frames;}
    }
    private static byte[] asset(Context context,String name,int size,String expected)throws Exception {
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        try(InputStream input=context.getAssets().open(name)) {
            byte[] buffer=new byte[512];int count;
            while((count=input.read(buffer))!=-1){output.write(buffer,0,count);if(output.size()>size)throw new IOException("Profile length");}
        }
        byte[] bytes=output.toByteArray();StringBuilder hash=new StringBuilder();
        for(byte value:MessageDigest.getInstance("SHA-256").digest(bytes))hash.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
        if(bytes.length!=size || !hash.toString().equals(expected))throw new IOException("Profile mismatch");
        return bytes;
    }
    public static boolean run(Context context,int channel,String path,AtomicReference<Frame> source,CountDownLatch configured,BooleanSupplier stopped,Consumer<String> log) {
        UsbDeviceConnection connection=null;UsbInterface claimed=null;UsbEndpoint endpoint=null;
        AtomicReference<byte[]> lastEncoded=new AtomicReference<>();boolean completed=false;GpuTiles gpuInUse=null;TileEncoder sessionEncoder=null;
        AtomicLong encodedFrames=new AtomicLong(),maxBytes=new AtomicLong();
        try {
            UsbManager usb=context.getSystemService(UsbManager.class);UsbDevice device=usb.getDeviceList().get(path);
            if(device==null || device.getVendorId()!=0x34c7 || device.getProductId()!=0x2114
                || device.getInterfaceCount()!=1 || !usb.hasPermission(device))throw new IOException("USB aygıtı/izni bulunamadı");
            UsbInterface face=device.getInterface(0);
            if(face.getId()!=0 || face.getEndpointCount()!=1 || face.getEndpoint(0).getAddress()!=1
                || face.getEndpoint(0).getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK)throw new IOException("Beklenmeyen USB arayüzü");
            endpoint=face.getEndpoint(0);connection=usb.openDevice(device);
            if(connection==null || !connection.claimInterface(face,false))throw new IOException("USB arayüzü açılamadı");
            claimed=face;final UsbDeviceConnection active=connection;final UsbEndpoint output=endpoint;
            EdidProbe.Report mode=EdidProbe.read((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),0);
            if(!mode.fullHdDetailedTiming)throw new IOException("Full-HD doğrulanmadı");
            byte[] legacy=asset(context,"video-tables.bin",138,"a2460869e9c72f2f36b34a2788d10eb02caf8828b6234923ccd074017ce3472d");
            byte[] huffman=asset(context,"video-huffman.bin",432,"75acdf4dd6bc748d4835d6b231939c3cc9f1e4510d565abfd4df6495057dff3f");
            // Fine tables (all coefficients 4, validated sharper on the mirror path) are written to the panel by
            // restartVideo below, so encoder and hardware always match. Oversized tiles are trimmed per tile.
            // 0.64 probe ('q2probe' pref): slot 1 fine, slot 2 vendor tables; every tile coded with the vendor tables and
            // header table bits = 2. Correct image => header bits select the panel table slot (per-tile quality possible).
            final boolean q2probe=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("q2probe",false);
            // 0.65 per-tile quality ('adaptive' pref, default on): slot 2 = vendor tables for fast-changing tiles.
            final boolean adaptiveQuality=!q2probe && FINE_QUALITY && context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("adaptive",true);
            VideoSetup.slot2Tables=q2probe || adaptiveQuality?legacy:null;
            byte[] quant=q2probe?legacy:FINE_QUALITY?JpegProfiles.fineTables():legacy;
            Runtime rt=Runtime.getRuntime();rt.gc(); // measurement: live heap, not uncollected garbage
            log.accept(String.format(java.util.Locale.ROOT,"Bellek: %d/%d MB kullanımda.\n",(rt.totalMemory()-rt.freeMemory())>>20,rt.maxMemory()>>20));
            TileEncoder encoder=new TileEncoder(quant,huffman,ENCODE_THREADS);encoder.budgeted=FINE_QUALITY;encoder.abgr=ABGR_FRAMES;
            sessionEncoder=encoder;
            if(q2probe){encoder.headerTable=2;log.accept("TABLO DENEMESİ: yuva 2 üretici tablosu, karolar başlık 2.\n");}
            if(adaptiveQuality){encoder.setCoarseTables(legacy);log.accept("Karo başına kalite: hareketli karolar üretici tablosuyla, sabitler ince.\n");}
            log.accept("Kalite: "+(FINE_QUALITY?"ince tablolar (4)":"üretici tabloları")+".\n");
            long until=SystemClock.elapsedRealtime()+8000;
            while(source.get()==null && !stopped.getAsBoolean() && SystemClock.elapsedRealtime()<until)Thread.sleep(20);
            Frame initial=source.get();
            if(initial==null || stopped.getAsBoolean())throw new IOException("Bağımsız ekran görüntüsü alınamadı");
            // Prepare the initial complete frame before starting the device video engine.
            // The KVM cursor is drawn into a copy of the frame; a cursor move alone also produces a new frame.
            final int[] composed=new int[1920*1080];
            final long[] lastFrame={initial.sequence},lastCursor={WorkspaceCursor.version(channel)},published={initial.sequence};
            // Measurement (0.46): every 10 s, frames encoded, mean/max encode time and re-encoded tiles per frame.
            final long[] window={SystemClock.elapsedRealtime(),0,0,0,0}; // start ms, frames, encode ns, max ns, changed tiles
            final long[] thermal={0,LIVE_FPS,0}; // full-frame thermal cap (0.74): last check ns, fps, last encode ns
            final GpuTiles gpu=gpuEnabled(context)?startGpu(context,quant,adaptiveQuality?legacy:null,huffman,initial,channel,composed,log):null;
            gpuInUse=gpu;
            if(gpu==null && initial.texture!=null)throw new IOException("Sıfır kopya için GPU gerekli");
            if(gpu!=null)encoder.backend=gpu;
            // 0.73: GPU work of frame N overlaps the wait for N-1 (sparse loop only; 'pipeline' pref, default on)
            encoder.pipeline=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean("pipeline",true);
            final boolean sparseMode=sparseEnabled(context);
            log.accept("Kip: "+(sparseMode?"seyrek (deneysel)":"tam kare")+".\n");
            byte[] firstBytes=null;
            // The image thread holds the buffer lock only while copying a newer frame into it: wait briefly (0.61).
            for(long until2=SystemClock.elapsedRealtime()+2000;firstBytes==null && !stopped.getAsBoolean() && SystemClock.elapsedRealtime()<until2;) {
                firstBytes=sparseMode?encodeSparseLocked(encoder,initial,channel,composed,0,0,stopped)
                    :encodeLocked(encoder,initial,channel,composed,stopped);
                if(firstBytes==null)Thread.sleep(2);
            }
            if(firstBytes==null)throw new IOException("İlk kare kilitlenemedi");
            final byte[] initialBytes=firstBytes;
            lastEncoded.set(initialBytes);encodedFrames.incrementAndGet();maxBytes.set(initialBytes.length);
            log.accept("İlk kare başlatmadan önce hazır: "+initialBytes.length+" bayt.\n");
            VideoSetup.restartVideo((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),q2probe?JpegProfiles.fineTables():quant,stopped);
            boolean cleared=EndpointState.ready((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),1);
            log.accept(cleared?"USB uç noktası durması temizlendi.\n":"USB uç noktası hazır.\n");
            configured.countDown();long setupUntil=SystemClock.elapsedRealtime()+8000;
            while(configured.getCount()>0 && !stopped.getAsBoolean() && SystemClock.elapsedRealtime()<setupUntil)configured.await(50,TimeUnit.MILLISECONDS);
            if(configured.getCount()>0 || stopped.getAsBoolean())throw new IOException("İki panel birlikte hazırlanamadı");
            log.accept("Bağımsız Android yüzeyi USB paneline bağlandı.\n");
            if(sparseMode) {
                log.accept("SEYREK KİP (deneysel): yalnız değişen karolar, panelin iki tamponuna göre.\n");
                streamSparse(context,encoder,source,channel,composed,initial,initialBytes,
                    (d,o,n,tm)->active.bulkTransfer(output,d,o,Math.min(n,4096),tm),stopped,log);
                completed=true;
                return true; // finally closes the connection; no full-frame recovery is needed (frames sent whole)
            }
            LiveStreamRunner.Result result=LiveStreamRunner.runUntilCancelled((after,stop)->{
                if(after<0)return new LiveStreamRunner.Packet(initial.sequence,initialBytes);
                Frame frame=source.get();if(frame==null)return null;
                long cursor=WorkspaceCursor.version(channel);
                if(frame.sequence==lastFrame[0] && cursor==lastCursor[0])return null;
                long tick=System.nanoTime();
                if(tick-thermal[0]>=5_000_000_000L) {
                    thermal[0]=tick;
                    int tenths=batteryTenths(context),capped=LiveStreamRunner.thermalFps(tenths,(int)thermal[1],LIVE_FPS);
                    if(capped!=thermal[1]){thermal[1]=capped;log.accept(String.format(java.util.Locale.ROOT,"Isı %.1f °C: yeni kare sınırı %d/sn.\n",tenths/10.0,capped));}
                }
                if(tick-thermal[2]<1_000_000_000L/thermal[1])return null; // over the cap: keep-alive repeats the last frame
                thermal[2]=tick;
                lastFrame[0]=frame.sequence;lastCursor[0]=cursor;
                long began=System.nanoTime();
                byte[] bytes=encodeLocked(encoder,frame,channel,composed,stop);
                if(bytes==null){lastFrame[0]=-1;return null;} // buffer being refilled with a newer frame: retry
                lastEncoded.set(bytes);
                long took=System.nanoTime()-began;
                window[1]++;window[2]+=took;window[3]=Math.max(window[3],took);window[4]+=8100-encoder.reusedTiles;
                long nowMs=SystemClock.elapsedRealtime();
                if(nowMs-window[0]>=10_000) {
                    double secs=(nowMs-window[0])/1000.0;
                    String gpuSplit="";
                    if(encoder.backend instanceof GpuTiles){long[] g=((GpuTiles)encoder.backend).nanos;long f=Math.max(1,window[1]);
                        gpuSplit=String.format(java.util.Locale.ROOT," GPU: yükleme %.1f, kodlama %.1f, okuma %.1f ms.",g[0]/1e6/f,g[1]/1e6/f,g[2]/1e6/f);g[0]=g[1]=g[2]=0;}
                    log.accept(String.format(java.util.Locale.ROOT,"Ölçüm: %.1f kare/sn, kodlama ort %.0f ms en çok %.0f ms, kare başına %d yeni karo.%s\n",
                        window[1]/secs,window[2]/1e6/Math.max(1,window[1]),window[3]/1e6,window[4]/Math.max(1,window[1]),gpuSplit));
                    window[0]=nowMs;window[1]=window[2]=window[3]=window[4]=0;
                }
                long count=encodedFrames.incrementAndGet();maxBytes.set(Math.max(maxBytes.get(),bytes.length));
                if(count==1)log.accept("İlk tam kare: "+bytes.length+" bayt.\n");
                return new LiveStreamRunner.Packet(++published[0],bytes);
            },(d,o,n,t)->active.bulkTransfer(output,d,o,Math.min(n,4096),t),null,LIVE_FPS,stopped,true);
            completed=true;
            log.accept("Durduruldu ("+result.elapsedNanos/1_000_000_000L+" sn): "+result.channels[0].uniqueFrames+" yeni, "+result.channels[0].repeatedFrames+" tekrar kare, "+result.channels[0].bytes+" bayt"
                +(result.channels[0].abortedFrames>0?", yarıda kesilen kare "+result.channels[0].abortedFrames:", son kare tam")
                +", en büyük kare "+maxBytes.get()+" bayt, bütçeye sığdırılan karo "+encoder.limitedTiles+".\n");
        } catch(Exception error){log.accept("Aktarım durdu: "+error.getMessage()+"; kodlanan "+encodedFrames.get()+", en büyük "+maxBytes.get()+" bayt.\n");}
        finally {
            if(!completed && !stopped.getAsBoolean() && connection!=null && endpoint!=null && lastEncoded.get()!=null) {
                final UsbDeviceConnection active=connection;final UsbEndpoint output=endpoint;long deadline=System.nanoTime()+2_000_000_000L;
                try {BulkWriter.send(lastEncoded.get(),(d,o,n,t)->active.bulkTransfer(output,d,o,n,t),()->stopped.getAsBoolean() || System.nanoTime()>=deadline,4096);}
                catch(Exception ignored){log.accept("Son tam kare kurtarması tamamlanamadı.\n");}
            }
            if(gpuInUse!=null)gpuInUse.close();
            if(sessionEncoder!=null)sessionEncoder.close();
            if(connection!=null){if(claimed!=null)connection.releaseInterface(claimed);connection.close();}
            log.accept("USB bağlantısı kapatıldı.\n");
        }
        return completed;
    }
}

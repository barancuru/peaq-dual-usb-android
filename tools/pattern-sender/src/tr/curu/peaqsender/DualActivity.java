package tr.curu.peaqsender;

import android.app.Activity;
import android.hardware.usb.*;
import android.os.Bundle;
import android.view.WindowManager;
import android.widget.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/** Bounded opposite-pattern test on two explicitly named, already initialized devices. */
public final class DualActivity extends Activity {
    private UsbManager manager;
    private final String[] paths = new String[2];
    private final byte[][] frames = new byte[2][];
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private TextView output;
    private Button start, stop;
    private boolean running;
    private int frameCount = 24;
    private long periodMillis = 500;
    private boolean dynamic;
    private final TileEncoder[] encoders = new TileEncoder[2];
    private final int[][] pixels = new int[2][];

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        manager = getSystemService(UsbManager.class);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(28,90,28,30);
        TextView title = new TextView(this);
        title.setText("PEAQ • İki panelde hareket testi"); title.setTextSize(22);
        layout.addView(title);
        output = new TextView(this); output.setTextSize(15); layout.addView(output);
        start = new Button(this); start.setText("12 saniyelik testi başlat"); layout.addView(start);
        stop = new Button(this); stop.setText("Durdur"); stop.setEnabled(false); layout.addView(stop);
        setContentView(layout);
        start.setEnabled(false);
        stop.setOnClickListener(v -> cancelled.set(true));
        start.setOnClickListener(v -> runOnce());
        try {
            int fps = getIntent().getIntExtra("fps", 2);
            dynamic=getIntent().getBooleanExtra("dynamic",false);
            if (fps != 2 && fps != 10 && !(dynamic && fps==5)) throw new IOException("Desteklenmeyen test hızı");
            if(dynamic && fps!=5) throw new IOException("Dinamik test hızı 5 olmalı");
            if (fps == 10) {
                frameCount = 100;
                periodMillis = 100;
                start.setText("10 saniyelik hızlı testi başlat");
            }
            paths[0] = getIntent().getStringExtra("first");
            paths[1] = getIntent().getStringExtra("second");
            if (paths[0] == null || paths[0].equals(paths[1])) throw new IOException("İki ayrı hedef gerekli");
            verify(paths[0]); verify(paths[1]);
            frames[0] = asset("own-center-frame.bin","241d9854d73afe66e5c77bda818d0ab7f4ae8a4c8d9a7d7f44af0b66f0e9fbdd");
            frames[1] = asset("own-right-frame.bin","83e1abc1a17c5f21a2cb7d7bf6b8966b7d8777e9db16e889447f516eebbfd590");
            if(dynamic) {
                frameCount=40; periodMillis=200;
                byte[] quant=profileAsset("video-tables.bin",138,"a2460869e9c72f2f36b34a2788d10eb02caf8828b6234923ccd074017ce3472d");
                byte[] huffman=profileAsset("video-huffman.bin",432,"75acdf4dd6bc748d4835d6b231939c3cc9f1e4510d565abfd4df6495057dff3f");
                for(int id=0;id<2;id++) {
                    encoders[id]=new TileEncoder(quant,huffman);
                    pixels[id]=new int[SyntheticFrames.WIDTH*SyntheticFrames.HEIGHT];
                }
                title.setText("PEAQ • Telefonda canlı kodlama testi");
                start.setText("8 saniyelik canlı kodlama testini başlat");
            }
            log("A: " + paths[0] + " • B: " + paths[1] + "\n"
                + "Her panelde " + frameCount + " kare; hedef hız " + fps + " kare/saniye.\n"
                + (dynamic?"A: beyaz, B: renkli kare; ters yönde hareket eder. Her kare telefonda kodlanır.\n"
                    :"Kareler merkez ve sağ arasında, zıt sırayla değişir.\n")
                + "Yalnızca hazır panellere görüntü gönderilir; başlatma komutu yok.\n");
            start.setEnabled(true);
        } catch (Exception error) { log("Hazırlık durdu: " + error.getMessage()); }
    }
    private UsbDevice verify(String path) throws IOException {
        UsbDevice live = manager.getDeviceList().get(path);
        if (live == null || live.getVendorId()!=0x34c7 || live.getProductId()!=0x2114
                || live.getInterfaceCount()!=1 || live.getInterface(0).getId()!=0 || !manager.hasPermission(live))
            throw new IOException("Bağlantı veya USB izni değişti: " + path);
        return live;
    }
    private byte[] asset(String name, String expected) throws Exception {
        return profileAsset(name,129665,expected);
    }
    private byte[] profileAsset(String name,int length,String expected) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream input = getAssets().open(name)) {
            byte[] buffer = new byte[4096]; int count;
            while ((count=input.read(buffer))!=-1) {
                bytes.write(buffer,0,count);
                if (bytes.size()>length) throw new IOException("Asset boyutu yanlış");
            }
        }
        byte[] value=bytes.toByteArray();
        StringBuilder hash=new StringBuilder();
        for (byte item: MessageDigest.getInstance("SHA-256").digest(value))
            hash.append(String.format(java.util.Locale.ROOT,"%02x",item&255));
        if (value.length!=length || !hash.toString().equals(expected)) throw new IOException("Asset özeti yanlış");
        return value;
    }
    private void runOnce() {
        if (running || cancelled.get()) return;
        running=true; start.setEnabled(false); stop.setEnabled(true);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        log("İki bağlantı hazırlanıyor...\n");
        new Thread(() -> {
            UsbDeviceConnection[] connections=new UsbDeviceConnection[2];
            UsbInterface[] claimed=new UsbInterface[2];
            UsbEndpoint[] endpoints=new UsbEndpoint[2];
            try {
                for (int id=0;id<2;id++) {
                    if (cancelled.get()) throw new IOException("Test iptal edildi");
                    UsbDevice live=verify(paths[id]);
                    UsbInterface selected=live.getInterface(0);
                    if (selected.getEndpointCount()!=1) throw new IOException("Beklenmeyen uç noktalar");
                    UsbEndpoint endpoint=selected.getEndpoint(0);
                    if (endpoint.getAddress()!=1 || endpoint.getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK)
                        throw new IOException("Beklenen bulk OUT 0x01 yok");
                    connections[id]=manager.openDevice(live);
                    if (connections[id]==null || !connections[id].claimInterface(selected,false))
                        throw new IOException("Arayüz açılamadı; zorla alınmadı");
                    claimed[id]=selected; endpoints[id]=endpoint;
                }
                log("Hareket testi başladı.\n");
                long started=System.nanoTime();
                DualStreamRunner.FrameProvider provider=(channel,index,stopRequested)-> {
                    if(!dynamic) return frames[(index+channel)%2];
                    SyntheticFrames.draw(pixels[channel],channel,index);
                    return encoders[channel].encode(pixels[channel],SyntheticFrames.WIDTH,SyntheticFrames.HEIGHT,stopRequested);
                };
                DualStreamRunner.Stats[] stats=DualStreamRunner.run(provider,
                    (d,o,n,t)->connections[0].bulkTransfer(endpoints[0],d,o,n,t),
                    (d,o,n,t)->connections[1].bulkTransfer(endpoints[1],d,o,n,t),frameCount,periodMillis,15000,cancelled::get);
                for (int id=0;id<2;id++) log((id==0?"A":"B") + ": " + stats[id].frames + " kare, "
                    + stats[id].bytes + " bayt, " + stats[id].calls + " çağrı; en uzun kare "
                    + stats[id].maxFrameNanos/1_000_000 + " ms.\n");
                if(dynamic) for(int id=0;id<2;id++) log((id==0?"A":"B")+" en uzun çizim+kodlama: "
                    +stats[id].maxEncodeNanos/1_000_000+" ms; yeni tile: "+encoders[id].cacheMisses()+"\n");
                log("Tamamlandı: " + (System.nanoTime()-started)/1_000_000 + " ms.\n");
            } catch (Exception error) { log("Test durdu: " + error.getMessage() + "\n"); }
            finally {
                for (int id=0;id<2;id++) if (connections[id]!=null) {
                    if (claimed[id]!=null) connections[id].releaseInterface(claimed[id]);
                    connections[id].close();
                }
                runOnUiThread(() -> {
                    stop.setEnabled(false);
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                    log("İki USB bağlantısı kapatıldı.\n");
                });
            }
        },"peaq-dual-coordinator").start();
    }
    private void log(String value) { runOnUiThread(() -> output.append(value)); }
    @Override protected void onStop() { cancelled.set(true); super.onStop(); }
    @Override protected void onDestroy() { cancelled.set(true); super.onDestroy(); }
}

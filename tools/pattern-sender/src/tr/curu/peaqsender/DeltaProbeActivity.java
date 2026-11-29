package tr.curu.peaqsender;

import android.app.Activity;
import android.hardware.usb.*;
import android.os.Bundle;
import android.widget.*;
import java.io.*;
import java.security.MessageDigest;
import java.util.concurrent.atomic.AtomicBoolean;

/** Original controlled sparse-update experiment, with explicit full-frame recovery. */
public final class DeltaProbeActivity extends Activity {
    private UsbManager manager;private UsbDevice selected;private TextView output;
    private Button baseline,delta,recover;private boolean busy,baselineReady;
    private FrameDelta.Frame baseFrame,targetFrame;private FrameDelta.Update update;
    private final AtomicBoolean cancelled=new AtomicBoolean(false);
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);manager=getSystemService(UsbManager.class);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(28,70,28,30);
        TextView title=new TextView(this);title.setText("PEAQ • Değişen blok testi");title.setTextSize(22);layout.addView(title);
        output=new TextView(this);output.setTextSize(16);layout.addView(output);
        baseline=new Button(this);baseline.setText("1 • Tam başlangıç görüntüsünü gönder");layout.addView(baseline);
        delta=new Button(this);delta.setText("2 • Yalnız değişen blokları gönder");delta.setEnabled(false);layout.addView(delta);
        recover=new Button(this);recover.setText("Tam hedef görüntüsünü gönder / kurtar");recover.setEnabled(false);layout.addView(recover);
        setContentView(layout);
        selected=manager.getDeviceList().get(getIntent().getStringExtra("target"));
        if(selected==null || selected.getVendorId()!=0x34c7 || selected.getProductId()!=0x2114 || !manager.hasPermission(selected)) {
            log("Seçilen aygıt veya USB izni bulunamadı.\n");baseline.setEnabled(false);return;
        }
        log("Hedef: "+selected.getDeviceName()+"\nİlk görüntü: siyah, üstte yeşil şerit, solda beyaz kare.\n"
            +"Sonra yalnız değişen bloklarla kare merkeze taşınır. Diğer panel değişmez.\n");
        baseline.setOnClickListener(v->run(0));delta.setOnClickListener(v->run(1));recover.setOnClickListener(v->run(2));
    }
    private byte[] huffman()throws Exception {
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(InputStream in=getAssets().open("video-huffman.bin")) {
            byte[] buffer=new byte[512];int count;
            while((count=in.read(buffer))!=-1){out.write(buffer,0,count);if(out.size()>432)throw new IOException("Profile size");}
        }
        byte[] bytes=out.toByteArray();StringBuilder hash=new StringBuilder();
        for(byte value:MessageDigest.getInstance("SHA-256").digest(bytes))hash.append(String.format(java.util.Locale.ROOT,"%02x",value&255));
        if(bytes.length!=432 || !hash.toString().equals("75acdf4dd6bc748d4835d6b231939c3cc9f1e4510d565abfd4df6495057dff3f"))throw new IOException("Profile mismatch");
        return bytes;
    }
    private void run(int mode) {
        if(busy || cancelled.get() || (mode==1 && !baselineReady))return;
        busy=true;baseline.setEnabled(false);delta.setEnabled(false);recover.setEnabled(false);
        new Thread(()->{
            UsbDeviceConnection connection=null;UsbInterface claimed=null;
            boolean passed=false;
            try {
                if(baseFrame==null) {
                    TileEncoder encoder=new TileEncoder(JpegProfiles.fineTables(),huffman());
                    baseFrame=FrameDelta.parse(encoder.encode(DamagePattern.scene(false),1920,1080,cancelled::get),8100);
                    targetFrame=FrameDelta.parse(encoder.encode(DamagePattern.scene(true),1920,1080,cancelled::get),8100);
                    update=FrameDelta.between(baseFrame,targetFrame);
                    if(update==null || update.changed!=512)throw new IOException("Unexpected synthetic delta");
                }
                UsbDevice live=manager.getDeviceList().get(selected.getDeviceName());
                if(live==null || live.getDeviceId()!=selected.getDeviceId() || live.getVendorId()!=0x34c7 || live.getProductId()!=0x2114
                    || live.getInterfaceCount()!=1 || !manager.hasPermission(live))throw new IOException("USB bağlantısı/izni değişti");
                UsbInterface face=live.getInterface(0);
                if(face.getId()!=0 || face.getEndpointCount()!=1 || face.getEndpoint(0).getAddress()!=1
                    || face.getEndpoint(0).getType()!=UsbConstants.USB_ENDPOINT_XFER_BULK)throw new IOException("USB arayüzü değişti");
                connection=manager.openDevice(live);
                if(connection==null || !connection.claimInterface(face,false))throw new IOException("Arayüz açılamadı");
                claimed=face;final UsbDeviceConnection active=connection;final UsbEndpoint endpoint=face.getEndpoint(0);
                if(mode!=1) {
                    EdidProbe.Report report=EdidProbe.read((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),0);
                    if(!report.fullHdDetailedTiming)throw new IOException("Full-HD doğrulanmadı");
                    if(getIntent().getBooleanExtra("videoRestart",false)) {
                        VideoSetup.restartVideo((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),JpegProfiles.fineTables(),cancelled::get);
                        log("Gözlenen video başlangıç sırası gönderildi.\n");
                    } else VideoSetup.applyTables((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),JpegProfiles.fineTables(),cancelled::get);
                    if(getIntent().getBooleanExtra("endpointCheck",false)) {
                        boolean cleared=EndpointState.ready((t,r,v,i,d,n,ms)->active.controlTransfer(t,r,v,i,d,n,ms),1);
                        log(cleared?"USB endpoint HALT temizlendi.\n":"USB endpoint HALT yok.\n");
                    }
                }
                byte[] bytes=mode==0?baseFrame.data:mode==1?update.data:targetFrame.data;
                long began=System.nanoTime();
                BulkWriter.Result result=BulkWriter.send(bytes,(d,o,n,ms)->active.bulkTransfer(endpoint,d,o,n,ms),cancelled::get,65536);
                log((mode==0?"Tam başlangıç":mode==1?"Kısmi güncelleme":"Tam hedef")+": "+result.bytes+" bayt, "+result.calls+" çağrı, "+(System.nanoTime()-began)/1_000_000+" ms.\n");
                if(mode==1)log("512 değişen blok gönderildi; diğer 7588 blok gönderilmedi. Fiziksel sonucu kontrol et.\n");
                passed=true;
            } catch(Exception error){log("Test durdu: "+error.getMessage()+"\n");}
            finally {
                if(connection!=null){if(claimed!=null)connection.releaseInterface(claimed);connection.close();}
                final boolean success=passed;
                runOnUiThread(()->{
                    baselineReady=mode==0 && success;busy=false;baseline.setEnabled(!cancelled.get());
                    delta.setEnabled(baselineReady);recover.setEnabled(targetFrame!=null && !cancelled.get());
                    log("USB bağlantısı kapatıldı.\n");
                });
            }
        },"peaq-sparse-probe").start();
    }
    private void log(String value){runOnUiThread(()->output.append(value));}
    @Override protected void onDestroy(){cancelled.set(true);super.onDestroy();}
}

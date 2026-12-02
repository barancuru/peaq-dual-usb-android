package tr.curu.peaqsender;

import android.app.*;
import android.content.*;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.*;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

public final class WorkspaceControlActivity extends Activity {
    private static final String GRANT_ACTION="tr.curu.peaqsender.WORKSPACE_USB_PERMISSION";
    private static WeakReference<WorkspaceControlActivity> current=new WeakReference<>(null);
    private static int[] ids={-1,-1};private static String report="";
    private TextView output,usbStatus,helperStatus;private Button launch;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Runnable helperTick=new Runnable(){@Override public void run(){
        boolean session=ids[0]>=0 && ids[1]>=0;
        helperStatus.setText("Helper: "+(session?"oturumda (A="+ids[0]+", B="+ids[1]+")":WorkspaceHelperControl.helperWaiting()?"çalışıyor, oturum bekliyor":"bağlı değil"));
        ui.postDelayed(this,1000);
    }};
    private UsbManager usb;
    private WorkspaceUsbTargets targets;
    private boolean serviceStarted,requesting,receiverRegistered;
    private static final int REPORT_LIMIT=20000;
    /** The report outlives activity recreation (e.g. windows moving when virtual displays close) and is mirrored to logcat. */
    static synchronized void log(String value) {
        android.util.Log.i("PEAQWorkspace",value.trim());
        report+=value;
        if(report.length()>REPORT_LIMIT) {
            int cut=report.indexOf('\n',report.length()-REPORT_LIMIT);
            report=cut>=0?report.substring(cut+1):report.substring(report.length()-REPORT_LIMIT);
        }
        WorkspaceControlActivity activity=current.get();
        if(activity!=null)activity.runOnUiThread(()->{if(activity.output!=null)activity.output.setText(report);});
    }
    /** Called by the service when its session has fully stopped. */
    static void sessionClosed() {
        ids=new int[]{-1,-1};
        WorkspaceControlActivity activity=current.get();
        if(activity!=null)activity.runOnUiThread(()->{if(activity.launch!=null)activity.launch.setEnabled(false);});
        log("Oturum kapandı. Yeni oturum için \"Oturumu yeniden hazırla\".\n");
    }
    static void displaysReady(int first,int second) {
        ids=new int[]{first,second};log("İki bağımsız Android ekranı hazır: A="+first+", B="+second+"\n");
        WorkspaceControlActivity activity=current.get();
        if(activity!=null) {
            activity.runOnUiThread(()->{
                ActivityManager manager=activity.getSystemService(ActivityManager.class);
                log("A'da Ayarlar izni: "+manager.isActivityStartAllowedOnDisplay(activity,first,new Intent(Settings.ACTION_SETTINGS))+"\n");
                log("B'de Chrome izni: "+manager.isActivityStartAllowedOnDisplay(activity,second,new Intent(Intent.ACTION_VIEW,Uri.parse("about:blank")).setPackage("com.android.chrome"))+"\n");
                if(activity.launch!=null)activity.launch.setEnabled(true);
            });
        }
    }
    /** USB attach/detach refreshes status; permission results continue the one-at-a-time request chain. */
    private final BroadcastReceiver usbEvents=new BroadcastReceiver(){
        @Override public void onReceive(Context context,Intent intent) {
            String action=intent.getAction();
            UsbDevice device=intent.getParcelableExtra(UsbManager.EXTRA_DEVICE,UsbDevice.class);
            String name=device!=null?device.getDeviceName():"?";
            if(GRANT_ACTION.equals(action)) {
                requesting=false;
                log("USB izni "+name+": "+(intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED,false)?"verildi":"verilmedi")+"\n");
                allowNewSession();refreshUsb();requestMissing();
            } else if(UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(action)) {
                if(!isPanel(device))return;
                log("Panel takıldı: "+name+"\n");allowNewSession();refreshUsb();requestMissing();
            } else if(UsbManager.ACTION_USB_DEVICE_DETACHED.equals(action)) {
                if(!isPanel(device))return;
                log("Panel çıkarıldı: "+name+"\n");refreshUsb();
            }
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);current=new WeakReference<>(this);
        applySparseExtra(getIntent()); // 0.51: kalıcı ayar
        // Keep display ids while a session is still running; a recreated screen must not forget it.
        if(!WorkspaceBridgeService.isRunning())ids=new int[]{-1,-1};
        if(!report.isEmpty())log("— Kontrol ekranı yeniden açıldı ("+new java.text.SimpleDateFormat("HH:mm:ss",java.util.Locale.ROOT).format(new java.util.Date())+") —\n");
        usb=getSystemService(UsbManager.class);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(28,70,28,30);
        TextView title=new TextView(this);title.setText("PEAQ • İki bağımsız Android çalışma alanı");title.setTextSize(22);layout.addView(title);
        usbStatus=new TextView(this);usbStatus.setTextSize(16);layout.addView(usbStatus);
        helperStatus=new TextView(this);helperStatus.setTextSize(16);layout.addView(helperStatus);
        output=new TextView(this);output.setTextSize(18);output.setText(report);
        ScrollView scroll=new ScrollView(this);scroll.addView(output);layout.addView(scroll,new LinearLayout.LayoutParams(-1,300));
        launch=new Button(this);launch.setText("İki Android test penceresini aç");launch.setEnabled(ids[0]>=0 && ids[1]>=0);layout.addView(launch);
        launch.setOnClickListener(v->{if(usbReady())launchPages();});
        // 0.60: starting the mirror opens no apps (no test pages, calculator or browser); DeX keeps whatever is open.
        Button apps=new Button(this);apps.setText("Panellere yansıtmayı başlat");layout.addView(apps);
        apps.setOnClickListener(v->{
            if(ids[0]<0 || ids[1]<0 || !usbReady())return;
            startService(new Intent(this,WorkspaceBridgeService.class).setAction(WorkspaceBridgeService.STREAM));
            log("Yansıtma başlatıldı.\n");
        });
        Button input=new Button(this);input.setText("Telefondan ekranları kontrol et");layout.addView(input);
        input.setOnClickListener(v->startActivity(new Intent(this,WorkspaceInputActivity.class)));
        // 0.62: the KVM probe button made room for this one (DeX gives native mouse/keyboard across the panels).
        Button dark=new Button(this);dark.setText("Telefon ekranını kapat (paneller açık kalır)");layout.addView(dark);
        dark.setOnClickListener(v->{
            if(WorkspaceBridgeService.phoneScreen(false))log("Telefon ekranı kapatıldı; açmak için güç düğmesine iki kez bas ya da oturumu durdur.\n");
            else log("Telefon ekranı kapatılamadı (oturum ya da helper yok).\n");
        });
        Button startHelper=new Button(this);startHelper.setText("Helper'ı telefondan başlat");layout.addView(startHelper);
        startHelper.setOnClickListener(v->startHelper());
        Button stopHelper=new Button(this);stopHelper.setText("Helper'ı kapat");layout.addView(stopHelper);
        stopHelper.setOnClickListener(v->{WorkspaceHelperControl.shutdownRequested=true;
            startService(new Intent(this,WorkspaceBridgeService.class).setAction(WorkspaceBridgeService.STOP));
            log("Helper'a kapanma isteği gönderildi.\n");});
        Button grant=new Button(this);grant.setText("Eksik USB izinlerini iste");layout.addView(grant);
        grant.setOnClickListener(v->{requesting=false;requestMissing();});
        Button rearm=new Button(this);rearm.setText("Oturumu yeniden hazırla");layout.addView(rearm);
        rearm.setOnClickListener(v->{
            rearm.setEnabled(false);log("Önceki oturum kapatılıyor…\n");
            if(WorkspaceBridgeService.isRunning())startService(new Intent(this,WorkspaceBridgeService.class).setAction(WorkspaceBridgeService.STOP));
            recreateWhenStopped(System.currentTimeMillis()+10000);
        });
        Button stop=new Button(this);stop.setText("Çalışma alanlarını durdur");layout.addView(stop);
        stop.setOnClickListener(v->startService(new Intent(this,WorkspaceBridgeService.class).setAction(WorkspaceBridgeService.STOP)));
        setContentView(layout);
        IntentFilter filter=new IntentFilter(GRANT_ACTION);
        filter.addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED);filter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        registerReceiver(usbEvents,filter,Context.RECEIVER_NOT_EXPORTED);receiverRegistered=true;
        refreshUsb();requestMissing();
        ui.post(helperTick);
    }
    private void startHelper() {
        if(WorkspaceHelperControl.helperWaiting() || (ids[0]>=0 && ids[1]>=0)){log("Helper zaten çalışıyor.\n");return;}
        if(ShizukuHelperStarter.running()) {
            if(!ShizukuHelperStarter.permitted()){rikka.shizuku.Shizuku.requestPermission(ShizukuHelperStarter.PERMISSION_REQUEST);log("Shizuku izni istendi; onaylayınca düğmeye yeniden bas.\n");return;}
            WorkspaceHelperControl.shutdownRequested=false;
            ShizukuHelperStarter.start(this,WorkspaceControlActivity::log);return;
        }
        try{getPackageManager().getPackageInfo(WorkspaceHelperLauncher.TERMUX,0);}
        catch(Exception missing){log("Termux bulunamadı.\n");return;}
        if(!WorkspaceHelperLauncher.runCommandAvailable(this)){startHelperByPaste();return;}
        if(checkSelfPermission(WorkspaceHelperLauncher.RUN_COMMAND_PERMISSION)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            log("Termux komut izni isteniyor.\n");
            requestPermissions(new String[]{WorkspaceHelperLauncher.RUN_COMMAND_PERMISSION},60);return;
        }
        WorkspaceHelperControl.shutdownRequested=false;
        log("Kablosuz hata ayıklama portu aranıyor…\n");
        WorkspaceHelperLauncher.findOwnAdbPort(this,port->{
            if(port<0){log("Port bulunamadı. Kablosuz hata ayıklama açık ve Wi-Fi bağlı mı?\n");return;}
            try {WorkspaceHelperLauncher.runTermuxScript(this,port);log("Termux'a helper başlatma isteği gönderildi (port "+port+").\n");}
            catch(Exception error){log("Termux komutu gönderilemedi: "+error.getClass().getSimpleName()+"\n");}
        });
    }
    /** Google Play Termux has no RUN_COMMAND: copy the ready command and open Termux so the operator pastes it once. */
    private void startHelperByPaste() {
        WorkspaceHelperControl.shutdownRequested=false;
        log("Termux'un bu sürümü dışarıdan komut almıyor. Port aranıyor…\n");
        WorkspaceHelperLauncher.findOwnAdbPort(this,port->{
            if(port<0){log("Port bulunamadı. Kablosuz hata ayıklama açık ve Wi-Fi bağlı mı?\n");return;}
            String command=WorkspaceHelperLauncher.SCRIPT.replace("/data/data/com.termux/files/home","~")+" "+port;
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("PEAQ helper",command));
            log("Komut panoya kopyalandı: "+command+"\nTermux'ta yapıştırıp Enter'a basın.\n");
            Intent termux=getPackageManager().getLaunchIntentForPackage(WorkspaceHelperLauncher.TERMUX);
            if(termux!=null)startActivity(termux.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        });
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results) {
        if(code!=60)return;
        if(results.length>0 && results[0]==android.content.pm.PackageManager.PERMISSION_GRANTED){log("Termux komut izni verildi.\n");startHelper();}
        else log("Termux komut izni verilmedi.\n");
    }
    private static boolean isPanel(UsbDevice device){return device!=null && device.getVendorId()==0x34c7 && device.getProductId()==0x2114;}
    private List<String> attachedPanels() {
        List<String> names=new ArrayList<>();
        for(UsbDevice device:usb.getDeviceList().values())if(isPanel(device))names.add(device.getDeviceName());
        return names;
    }
    private boolean permitted(String path) {
        UsbDevice device=path==null?null:usb.getDeviceList().get(path);
        return isPanel(device) && usb.hasPermission(device);
    }
    private boolean usbReady() {
        if(targets!=null && permitted(targets.first) && permitted(targets.second))return true;
        log("Önce iki panel takılı ve USB izinleri verilmiş olmalı.\n");requesting=false;requestMissing();return false;
    }
    /** Chooses A/B (keeping the started session's choice) and starts the bridge service once both panels exist. */
    private void refreshUsb() {
        if(!serviceStarted)targets=WorkspaceUsbTargets.choose(getIntent().getStringExtra("first"),getIntent().getStringExtra("second"),attachedPanels());
        StringBuilder text=new StringBuilder("USB: ");
        if(targets==null)text.append(attachedPanels().size()).append(" panel takılı; iki panel bekleniyor.");
        else {
            text.append("A=").append(targets.first).append(permitted(targets.first)?" (izin var)":attached(targets.first)?" (izin yok)":" (takılı değil)");
            text.append(", B=").append(targets.second).append(permitted(targets.second)?" (izin var)":attached(targets.second)?" (izin yok)":" (takılı değil)");
            if(targets.automatic)text.append("\nYollar otomatik seçildi (yol sırası). A/B'nin doğru panelde olduğunu kontrol edin.");
        }
        if(serviceStarted)text.append("\nOturum bu yollarla başladı. Yollar değiştiyse \"Oturumu yeniden hazırla\".");
        usbStatus.setText(text);
        // Start only with both permissions: a connected-device foreground service needs them (else SecurityException).
        if(!serviceStarted && WorkspaceBridgeService.isRunning())serviceStarted=true; // Session already owned by a running service.
        if(!serviceStarted && targets!=null && permitted(targets.first) && permitted(targets.second)) {
            serviceStarted=true;log("İki panel hazır; oturum hazırlanıyor.\n");
            startForegroundService(new Intent(this,WorkspaceBridgeService.class).putExtra("first",targets.first).putExtra("second",targets.second));
        }
    }
    /** After a replug the previous session is over; let refreshUsb choose paths again and prepare a new one. */
    private void allowNewSession() {
        if(serviceStarted && !WorkspaceBridgeService.isRunning()){serviceStarted=false;log("Önceki oturum bitmiş; yeni oturum otomatik hazırlanacak.\n");}
    }
    private void recreateWhenStopped(long deadline) {
        if(isFinishing() || isDestroyed())return;
        if(!WorkspaceBridgeService.isRunning()){recreate();return;}
        if(System.currentTimeMillis()>deadline){log("Önceki oturum 10 sn içinde kapanmadı; yeniden hazırlanmadı.\n");return;}
        new Handler(Looper.getMainLooper()).postDelayed(()->recreateWhenStopped(deadline),250);
    }
    private boolean attached(String path){return path!=null && usb.getDeviceList().containsKey(path);}
    /** Requests at most one permission at a time; the grant broadcast continues with the next missing panel. */
    private void requestMissing() {
        if(requesting || targets==null)return;
        for(String path:new String[]{targets.first,targets.second}) {
            UsbDevice device=usb.getDeviceList().get(path);
            if(isPanel(device) && !usb.hasPermission(device)) {
                requesting=true;log("USB izni isteniyor: "+(path.equals(targets.first)?"A ":"B ")+path+"\n");
                usb.requestPermission(device,PendingIntent.getBroadcast(this,50,new Intent(GRANT_ACTION).setPackage(getPackageName()),
                    PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_MUTABLE));
                return;
            }
        }
    }
    private void launchPages() {
        if(ids[0]<0 || ids[1]<0)return;
        for(int id=0;id<2;id++) {
            Intent page=new Intent(this,WorkspacePageActivity.class).putExtra("label",id==0?"A":"B")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_MULTIPLE_TASK);
            try {startActivity(page,ActivityOptions.makeBasic().setLaunchDisplayId(ids[id]).toBundle());log("Test penceresi "+id+" başlatıldı.\n");}
            catch(Exception error){log("Pencere açılamadı: "+error.getClass().getSimpleName()+"\n");}
        }
        startService(new Intent(this,WorkspaceBridgeService.class).setAction(WorkspaceBridgeService.STREAM));
    }
    /** Re-delivered by USB_DEVICE_ATTACHED once this app is the panel's default handler (singleTask). */
    /** {@code --ez sparse true|false} is stored, so it survives process restarts and system relaunches (0.51). */
    private void applySparseExtra(Intent intent) {
        if(intent==null)return;
        for(String key:new String[]{"sparse","gpu","q2probe","adaptive","gpuprofile","pipeline"}) { // 0.54: gpu; 0.64: q2probe; 0.65: adaptive
            if(!intent.hasExtra(key))continue;
            boolean on=intent.getBooleanExtra(key,false);
            getSharedPreferences(WorkspaceUsbStream.PREFS,MODE_PRIVATE).edit().putBoolean(key,on).apply();
            log((key.equals("gpu")?"GPU kodlama":key.equals("q2probe")?"Tablo denemesi":key.equals("adaptive")?"Karo başına kalite":key.equals("gpuprofile")?"GPU profili":key.equals("pipeline")?"GPU boru hattı":"Seyrek kip")+" ayarı: "+(on?"açık":"kapalı")+" (sonraki oturumdan itibaren).\n");
        }
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        applySparseExtra(intent);
        if(UsbManager.ACTION_USB_DEVICE_ATTACHED.equals(intent.getAction())){allowNewSession();refreshUsb();requestMissing();}
    }
    @Override protected void onDestroy(){
        ui.removeCallbacks(helperTick);
        if(receiverRegistered){unregisterReceiver(usbEvents);receiverRegistered=false;}
        if(current.get()==this)current.clear();super.onDestroy();
    }
}

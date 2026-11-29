package tr.curu.peaqsender;

import android.app.*;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.hardware.display.*;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.widget.*;

/** Read-only platform capability probe; no USB, screen capture or foreign app launch. */
public final class WorkspaceProbeActivity extends Activity {
    private final VirtualDisplay[] displays=new VirtualDisplay[2];
    private final ImageReader[] readers=new ImageReader[2];
    private final Presentation[] windows=new Presentation[2];
    private final int[] frames=new int[2];
    private final Handler main=new Handler(Looper.getMainLooper());
    private TextView output;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(28,70,28,30);
        TextView title=new TextView(this);title.setText("PEAQ • Bağımsız Android ekranı kontrolü");title.setTextSize(22);layout.addView(title);
        output=new TextView(this);output.setTextSize(18);layout.addView(output);
        Button close=new Button(this);close.setText("Sanal ekranları kapat");close.setOnClickListener(v->release());layout.addView(close);
        setContentView(layout);
        try {
            DisplayManager manager=getSystemService(DisplayManager.class);
            for(int id=0;id<2;id++) {
                final int channel=id;
                readers[id]=ImageReader.newInstance(1920,1080,PixelFormat.RGBA_8888,3);
                readers[id].setOnImageAvailableListener(reader->{try(Image image=reader.acquireLatestImage()){if(image!=null)frames[channel]++;}},main);
                displays[id]=manager.createVirtualDisplay("PEAQ-workspace-probe-"+id,1920,1080,240,readers[id].getSurface(),
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY|DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION);
                if(displays[id]==null)throw new IllegalStateException("Sanal ekran oluşturulamadı");
                int displayId=displays[id].getDisplay().getDisplayId();
                Intent own=new Intent(this,CaptureActivity.class);
                Intent settings=new Intent(Settings.ACTION_SETTINGS);
                Intent browser=new Intent(Intent.ACTION_VIEW,Uri.parse("about:blank")).setPackage("com.android.chrome");
                output.append((id==0?"A":"B")+": Android displayId="+displayId+", 1920×1080\n"
                    +"Kendi uygulamamız: "+getSystemService(ActivityManager.class).isActivityStartAllowedOnDisplay(this,displayId,own)+"\n"
                    +"Ayarlar: "+getSystemService(ActivityManager.class).isActivityStartAllowedOnDisplay(this,displayId,settings)+"\n"
                    +"Chrome: "+getSystemService(ActivityManager.class).isActivityStartAllowedOnDisplay(this,displayId,browser)+"\n");
                windows[id]=new Presentation(this,displays[id].getDisplay());
                TextView label=new TextView(windows[id].getContext());label.setText((id==0?"Çalışma alanı A":"Çalışma alanı B")+"\n1920×1080");
                label.setTextSize(40);label.setTextColor(android.graphics.Color.WHITE);label.setBackgroundColor(id==0?0xff004d40:0xff123c76);
                windows[id].setContentView(label);windows[id].show();
            }
            main.postDelayed(()->output.append("Üretilen yüzey kareleri: A="+frames[0]+", B="+frames[1]+"\n"),1500);
            main.postDelayed(this::release,20000);
        } catch(Exception error){output.append("Kontrol durdu: "+error.getClass().getSimpleName()+": "+error.getMessage()+"\n");release();}
    }
    private void release() {
        main.removeCallbacksAndMessages(null);
        for(int id=0;id<2;id++) {
            if(windows[id]!=null){windows[id].dismiss();windows[id]=null;}
            if(displays[id]!=null){displays[id].release();displays[id]=null;}
            if(readers[id]!=null){readers[id].close();readers[id]=null;}
        }
    }
    @Override protected void onDestroy(){release();super.onDestroy();}
}


package tr.curu.peaqsender;

import android.app.*;
import android.content.Intent;
import android.graphics.*;
import android.media.projection.MediaProjectionManager;
import android.media.projection.MediaProjectionConfig;
import android.os.Build;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.lang.ref.WeakReference;

/** Normal per-session Android consent, with an original animated source for first validation. */
public final class CaptureActivity extends Activity {
    private static WeakReference<CaptureActivity> current=new WeakReference<>(null);
    private static String lastReport="";
    private TextView output;
    private Button share;
    private String first,second;
    private static String selectedFirst,selectedSecond;
    private boolean comparison;
    private boolean quality;
    private boolean fine;
    private StreamPlan plan;
    private boolean solo;
    static synchronized void report(String text) {
        lastReport+=text;
        if(lastReport.length()>8000) lastReport=lastReport.substring(lastReport.length()-8000);
        CaptureActivity activity=current.get();
        if(activity!=null) activity.runOnUiThread(()->activity.output.setText(lastReport));
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state); current=new WeakReference<>(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        first=getIntent().getStringExtra("first");second=getIntent().getStringExtra("second");
        if(first==null)first=selectedFirst;
        if(second==null)second=selectedSecond;
        selectedFirst=first;selectedSecond=second;
        quality=getIntent().getBooleanExtra("quality",false);
        comparison=quality || getIntent().getBooleanExtra("compare",false);
        fine=!comparison && getIntent().getBooleanExtra("fine",true);
        solo=getIntent().getBooleanExtra("solo",false);
        try {plan=StreamPlan.of(getIntent().getIntExtra("fps",comparison?2:5));}
        catch(IllegalArgumentException error) {
            TextView invalid=new TextView(this);invalid.setText("Desteklenmeyen test hızı");setContentView(invalid);return;
        }
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(24,50,24,16);
        TextView title=new TextView(this);title.setText("PEAQ • Canlı telefon görüntüsü");title.setTextSize(22);layout.addView(title);
        TextView note=new TextView(this);note.setText(solo
            ?"Tek panel hız testi: yalnızca A'ya yeni görüntü gönderilir; B son görüntüsünde kalır. Hedef 60 kare/sn, 10 saniye."
            :quality
            ?plan.seconds+" saniyelik kalite testi: iki panelde aynı 1:1 merkez görüntü. A mevcut kalite, B daha ince kodlama; kenarlar kırpılır."
            :comparison
            ?plan.seconds+" saniyelik netlik karşılaştırması: A tüm görüntüyü sığdırır; B ortayı küçültmeden gösterir (kenarlar kırpılır)."
            :(fine?"Yüksek kalite • tüm görüntü iki panele sığdırılır. "
                :"Paylaştığın görüntü iki panelde de görünür. ")
            +plan.fps+" kare/sn • "+plan.seconds+" saniyelik test.\n"
            +"İlk denemede bu ekrandaki hareketi kontrol edeceğiz. Görüntü ve ses kaydedilmez.");layout.addView(note);
        share=new Button(this);share.setText("Ekran paylaşımını başlat");layout.addView(share);
        share.setEnabled(first!=null && second!=null && !first.equals(second));
        share.setOnClickListener(v->{
            share.setEnabled(false);
            MediaProjectionManager projection=getSystemService(MediaProjectionManager.class);
            Intent consent=Build.VERSION.SDK_INT>=34
                ?projection.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                :projection.createScreenCaptureIntent();
            startActivityForResult(consent,1);
        });
        Button stop=new Button(this);stop.setText("Yansıtmayı durdur");layout.addView(stop);
        stop.setOnClickListener(v->startService(new Intent(this,MirrorService.class).setAction(MirrorService.STOP)));
        layout.addView(new MotionView(),new LinearLayout.LayoutParams(-1,150));
        output=new TextView(this);output.setTextSize(18);output.setText(lastReport);
        ScrollView scroll=new ScrollView(this);scroll.addView(output);layout.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(layout);
    }
    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // The system's app-sharing picker may relaunch MAIN without attachment extras.
        // Keep the explicitly selected, current-session paths; never guess by duplicate serials.
        if(intent.getStringExtra("first")!=null)first=selectedFirst=intent.getStringExtra("first");
        if(intent.getStringExtra("second")!=null)second=selectedSecond=intent.getStringExtra("second");
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(request!=1)return;
        if(result!=RESULT_OK || data==null) {
            report("Paylaşım izni verilmedi.\n");
            share.setEnabled(first!=null && second!=null && !first.equals(second));
            return;
        }
        synchronized(CaptureActivity.class) {lastReport="";}
        Intent service=new Intent(this,MirrorService.class).putExtra("consent",data).putExtra("result",result)
            .putExtra("first",first).putExtra("second",second).putExtra("compare",comparison).putExtra("quality",quality).putExtra("fine",fine).putExtra("fps",plan.fps).putExtra("solo",solo);
        startForegroundService(service);
    }
    @Override protected void onDestroy() {if(current.get()==this)current.clear();super.onDestroy();}
    private final class MotionView extends View {
        final Paint paint=new Paint();final long began=android.os.SystemClock.elapsedRealtime();
        MotionView(){super(CaptureActivity.this);}
        @Override public void onDraw(Canvas canvas) {
            canvas.drawColor(Color.BLACK);
            long elapsed=android.os.SystemClock.elapsedRealtime()-began;
            float x=(elapsed/8) % Math.max(1,getWidth()-110);
            paint.setColor(Color.CYAN);canvas.drawRect(x,12,x+100,112,paint);
            paint.setColor(Color.WHITE);
            paint.setTextAlign(comparison?Paint.Align.CENTER:Paint.Align.LEFT);
            paint.setTextSize(comparison?36:24);
            canvas.drawText(comparison?"Aa Bb İı Şş • 0123456789":"Canlı test • "+elapsed/1000+" sn",
                comparison?getWidth()/2f:12,144,paint);
            postInvalidateOnAnimation();
        }
    }
}

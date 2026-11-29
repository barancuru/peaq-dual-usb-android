package tr.curu.peaqsender;

import android.app.Activity;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.widget.*;

/** Phone-local preview and constrained input into the two user-created workspaces only. */
public final class WorkspaceInputActivity extends Activity {
    private int channel;private EditText text;
    private void failed(){Toast.makeText(this,"Çalışma alanı bağlantısı etkin değil veya giriş desteklenmedi",Toast.LENGTH_SHORT).show();}
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(12,28,12,12);
        LinearLayout toolbar=new LinearLayout(this);layout.addView(toolbar);
        Spinner select=new Spinner(this);select.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"Ekran A","Ekran B"}));toolbar.addView(select);
        select.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener(){
            @Override public void onItemSelected(AdapterView<?> parent,View view,int position,long id){channel=position;}
            @Override public void onNothingSelected(AdapterView<?> parent){}
        });
        for(int code:new int[]{KeyEvent.KEYCODE_BACK,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_DEL}) {
            Button key=new Button(this);key.setText(code==KeyEvent.KEYCODE_BACK?"Geri":code==KeyEvent.KEYCODE_ENTER?"Enter":"Sil");
            key.setOnClickListener(v->{if(!WorkspaceBridgeService.key(channel,code))failed();});toolbar.addView(key);
        }
        layout.addView(new Preview(),new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout typing=new LinearLayout(this);layout.addView(typing);
        text=new EditText(this);text.setSingleLine(true);text.setHint("Seçili ekrana yazılacak metin");typing.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        Button send=new Button(this);send.setText("Gönder");typing.addView(send);
        send.setOnClickListener(v->{if(WorkspaceBridgeService.text(channel,text.getText().toString()))text.setText("");else failed();});
        setContentView(layout);
    }
    private final class Preview extends View {
        final Paint paint=new Paint(3);final RectF area=new RectF();
        final long[] sequences={-1,-1};final Bitmap[] bitmaps=new Bitmap[2];private int[] opaque;
        boolean touching;
        Preview(){super(WorkspaceInputActivity.this);setFocusable(false);}
        @Override protected void onDraw(Canvas canvas) {
            canvas.drawColor(Color.BLACK);WorkspaceUsbStream.Frame frame=WorkspaceBridgeService.preview(channel);
            if(frame!=null && frame.rgb!=null && frame.sequence!=sequences[channel]) { // 0.79: zero-copy frames have no CPU pixels
                if(opaque==null)opaque=new int[1920*1080];
                for(int i=0;i<opaque.length;i++)opaque[i]=frame.rgb[i]|0xff000000;
                if(bitmaps[channel]==null)bitmaps[channel]=Bitmap.createBitmap(1920,1080,Bitmap.Config.ARGB_8888);
                bitmaps[channel].setPixels(opaque,0,1920,0,0,1920,1080);sequences[channel]=frame.sequence;
            }
            float scale=Math.min(getWidth()/1920f,getHeight()/1080f),w=1920*scale,h=1080*scale;
            area.set((getWidth()-w)/2,(getHeight()-h)/2,(getWidth()+w)/2,(getHeight()+h)/2);
            if(frame!=null && bitmaps[channel]!=null)canvas.drawBitmap(bitmaps[channel],null,area,paint);
            else {paint.setColor(Color.WHITE);paint.setTextSize(30);canvas.drawText("Çalışma alanı bekleniyor",30,60,paint);}
            postInvalidateDelayed(100);
        }
        @Override public boolean onTouchEvent(MotionEvent event) {
            int action=event.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){if(!area.contains(event.getX(),event.getY()))return false;touching=true;}
            if(!touching)return false;
            if(action==MotionEvent.ACTION_CANCEL)action=MotionEvent.ACTION_UP;
            if(action!=0 && action!=1 && action!=2)return true;
            float x=Math.max(0,Math.min(1919,(event.getX()-area.left)*1920/area.width()));
            float y=Math.max(0,Math.min(1079,(event.getY()-area.top)*1080/area.height()));
            if(!WorkspaceBridgeService.pointer(channel,action,x,y) && action==0)failed();
            if(action==1){touching=false;performClick();}return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override protected void onDetachedFromWindow(){super.onDetachedFromWindow();for(Bitmap bitmap:bitmaps)if(bitmap!=null)bitmap.recycle();}
    }
}

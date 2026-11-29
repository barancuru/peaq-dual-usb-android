package tr.curu.peaqsender;

import android.app.Activity;
import android.graphics.*;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.view.*;
import android.widget.*;
import java.util.ArrayDeque;

/**
 * KVM feasibility probe (K0). Captures a Bluetooth mouse (pointer capture) and keyboard on the phone screen, logs what
 * Android delivers, and optionally forwards it to workspace A or B through the helper. The cursor is only drawn on the
 * phone-side preview here; drawing it into the panel frame is K1.
 * Hotkeys while captured: Ctrl+Alt+Esc releases capture, Ctrl+Alt+Left/Right selects A/B.
 */
public final class KvmProbeActivity extends Activity {
    private static final String TAG="PEAQKvm";
    private int channel;private boolean forward=true,captured;
    private float cursorX=960,cursorY=540;private int buttons;
    private TextView status,logView;private Preview preview;
    private final ArrayDeque<String> lines=new ArrayDeque<>();
    private long moveWindowStart;private int moveEvents,forwardFailures;private float moveDx,moveDy;

    private void log(String line) {
        Log.i(TAG,line);
        lines.addLast(line);while(lines.size()>16)lines.removeFirst();
        StringBuilder text=new StringBuilder();for(String value:lines)text.append(value).append('\n');
        if(logView!=null)logView.setText(text);
    }
    private void updateStatus() {
        status.setText("Hedef: "+(channel==0?"A":"B")+" • Yakalama: "+(captured?"AÇIK":"kapalı")+" • Yönlendirme: "+(forward?"açık":"kapalı")
            +"\nİmleç: "+(int)cursorX+","+(int)cursorY+" • düğmeler="+buttons+" • gönderilemeyen="+forwardFailures
            +"\nÇıkış: Ctrl+Alt+Esc • Ekran: Ctrl+Alt+←/→");
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout layout=new LinearLayout(this);layout.setOrientation(LinearLayout.VERTICAL);layout.setPadding(16,60,16,16);
        TextView title=new TextView(this);title.setText("PEAQ • KVM denemesi (K0)");title.setTextSize(20);layout.addView(title);
        status=new TextView(this);status.setTextSize(14);layout.addView(status);
        LinearLayout row=new LinearLayout(this);layout.addView(row);
        Button capture=new Button(this);capture.setText("Fareyi yakala");row.addView(capture);
        capture.setOnClickListener(v->{preview.requestFocus();preview.requestPointerCapture();log("Yakalama istendi.");});
        Button target=new Button(this);target.setText("A/B");row.addView(target);
        target.setOnClickListener(v->{channel=1-channel;WorkspaceCursor.move(channel,(int)cursorX,(int)cursorY);log("Hedef: "+(channel==0?"A":"B"));updateStatus();});
        Button relay=new Button(this);relay.setText("Yönlendir");row.addView(relay);
        relay.setOnClickListener(v->{forward=!forward;log("Yönlendirme "+(forward?"açık":"kapalı"));updateStatus();});
        preview=new Preview();layout.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        logView=new TextView(this);logView.setTextSize(12);logView.setTypeface(Typeface.MONOSPACE);layout.addView(logView,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(layout);
        preview.setOnCapturedPointerListener((view,event)->{onCaptured(event);return true;});
        StringBuilder devices=new StringBuilder("Girdi aygıtları:");
        for(int id:InputDevice.getDeviceIds()){InputDevice device=InputDevice.getDevice(id);
            if(device!=null && device.isExternal())devices.append(" [").append(id).append(' ').append(device.getName()).append(" src=0x").append(Integer.toHexString(device.getSources())).append(']');}
        log(devices.toString());
        log("Oturum: "+(WorkspaceBridgeService.preview(0)!=null?"açık":"yok/akış başlamadı"));
        updateStatus();
    }
    @Override public void onPointerCaptureChanged(boolean hasCapture) {
        captured=hasCapture;log("Pointer capture: "+(hasCapture?"VERİLDİ":"bırakıldı"));updateStatus();
    }
    private void send(int action,int actionButton,float vscroll,float hscroll) {
        WorkspaceCursor.move(channel,(int)cursorX,(int)cursorY);
        if(!forward)return;
        if(!WorkspaceBridgeService.mouse(channel,action,cursorX,cursorY,buttons,actionButton,vscroll,hscroll))forwardFailures++;
    }
    private void onCaptured(MotionEvent event) {
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_MOVE || action==MotionEvent.ACTION_HOVER_MOVE) {
            float dx=0,dy=0;
            for(int h=0;h<event.getHistorySize();h++){dx+=event.getHistoricalX(h);dy+=event.getHistoricalY(h);}
            dx+=event.getX();dy+=event.getY();
            cursorX=Math.max(0,Math.min(1919,cursorX+dx));cursorY=Math.max(0,Math.min(1079,cursorY+dy));
            buttons=event.getButtonState();
            send(buttons!=0?MotionEvent.ACTION_MOVE:MotionEvent.ACTION_HOVER_MOVE,0,0,0);
            long now=SystemClock.uptimeMillis();moveEvents++;moveDx+=dx;moveDy+=dy;
            if(now-moveWindowStart>=1000) {
                log("hareket: "+moveEvents+" olay/sn, Σdx="+(int)moveDx+" Σdy="+(int)moveDy+" kaynak=0x"+Integer.toHexString(event.getSource()));
                moveWindowStart=now;moveEvents=0;moveDx=0;moveDy=0;
            }
        } else if(action==MotionEvent.ACTION_DOWN) {buttons=event.getButtonState();send(MotionEvent.ACTION_DOWN,0,0,0);log("DOWN düğmeler="+buttons);}
        else if(action==MotionEvent.ACTION_UP) {buttons=event.getButtonState();send(MotionEvent.ACTION_UP,0,0,0);log("UP");}
        else if(action==MotionEvent.ACTION_BUTTON_PRESS) {buttons=event.getButtonState();send(action,event.getActionButton(),0,0);log("BUTTON_PRESS "+event.getActionButton());}
        else if(action==MotionEvent.ACTION_BUTTON_RELEASE) {buttons=event.getButtonState();send(action,event.getActionButton(),0,0);log("BUTTON_RELEASE "+event.getActionButton());}
        else if(action==MotionEvent.ACTION_SCROLL) {
            float v=event.getAxisValue(MotionEvent.AXIS_VSCROLL),h=event.getAxisValue(MotionEvent.AXIS_HSCROLL);
            send(action,0,v,h);log("SCROLL v="+v+" h="+h);
        } else log("diğer: "+MotionEvent.actionToString(action));
        updateStatus();preview.invalidate();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        InputDevice device=event.getDevice();
        int unicode=event.getUnicodeChar();
        log("tuş "+(event.getAction()==KeyEvent.ACTION_DOWN?"↓":"↑")+" "+KeyEvent.keyCodeToString(event.getKeyCode())
            +" meta=0x"+Integer.toHexString(event.getMetaState())+" tekrar="+event.getRepeatCount()+" scan="+event.getScanCode()
            +" aygıt="+event.getDeviceId()+(device!=null?"("+device.getName()+")":"")+(unicode>0?" karakter='"+(char)unicode+"'":""));
        if(!captured)return super.dispatchKeyEvent(event);
        if(event.getAction()==KeyEvent.ACTION_DOWN && event.isCtrlPressed() && event.isAltPressed()) {
            int code=event.getKeyCode();
            if(code==KeyEvent.KEYCODE_ESCAPE){preview.releasePointerCapture();return true;}
            if(code==KeyEvent.KEYCODE_DPAD_LEFT || code==KeyEvent.KEYCODE_DPAD_RIGHT) {
                channel=code==KeyEvent.KEYCODE_DPAD_LEFT?0:1;WorkspaceCursor.move(channel,(int)cursorX,(int)cursorY);
                log("Hedef: "+(channel==0?"A":"B"));updateStatus();return true;
            }
        }
        if(forward && !WorkspaceBridgeService.keyEvent(channel,event)){forwardFailures++;log("  → iletilemedi (sistem tuşu ya da oturum yok)");}
        updateStatus();return true;
    }
    private final class Preview extends View {
        final Paint paint=new Paint(3);final RectF area=new RectF();
        final long[] sequences={-1,-1};final Bitmap[] bitmaps=new Bitmap[2];private int[] opaque;
        Preview(){super(KvmProbeActivity.this);setFocusable(true);setFocusableInTouchMode(true);}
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
            float cx=area.left+cursorX*scale,cy=area.top+cursorY*scale;
            paint.setColor(Color.RED);paint.setStrokeWidth(3);
            canvas.drawLine(cx-12,cy,cx+12,cy,paint);canvas.drawLine(cx,cy-12,cx,cy+12,paint);
            postInvalidateDelayed(150);
        }
        /** Touch on the preview acts as a mouse at that point (left button): tests mouse injection without a real mouse. */
        @Override public boolean onTouchEvent(MotionEvent event) {
            int action=event.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN && !area.contains(event.getX(),event.getY()))return false;
            cursorX=Math.max(0,Math.min(1919,(event.getX()-area.left)*1920/area.width()));
            cursorY=Math.max(0,Math.min(1079,(event.getY()-area.top)*1080/area.height()));
            if(action==MotionEvent.ACTION_DOWN) {
                buttons=0;send(MotionEvent.ACTION_HOVER_MOVE,0,0,0);
                buttons=MotionEvent.BUTTON_PRIMARY;send(MotionEvent.ACTION_DOWN,0,0,0);send(MotionEvent.ACTION_BUTTON_PRESS,MotionEvent.BUTTON_PRIMARY,0,0);
                log("dokunma→fare tık "+(channel==0?"A":"B")+" @"+(int)cursorX+","+(int)cursorY);
            } else if(action==MotionEvent.ACTION_MOVE) send(MotionEvent.ACTION_MOVE,0,0,0);
            else if(action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL) {
                buttons=0;send(MotionEvent.ACTION_BUTTON_RELEASE,MotionEvent.BUTTON_PRIMARY,0,0);send(MotionEvent.ACTION_UP,0,0,0);
                send(MotionEvent.ACTION_HOVER_MOVE,0,0,0);performClick();
            }
            updateStatus();invalidate();return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
        @Override protected void onDetachedFromWindow(){super.onDetachedFromWindow();for(Bitmap bitmap:bitmaps)if(bitmap!=null)bitmap.recycle();}
    }
    @Override protected void onDestroy(){WorkspaceCursor.hide();super.onDestroy();}
}

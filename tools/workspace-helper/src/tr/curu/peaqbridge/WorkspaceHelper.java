package tr.curu.peaqbridge;

import android.content.*;
import android.content.pm.ApplicationInfo;
import android.app.Application;
import android.app.Instrumentation;
import android.hardware.display.*;
import android.os.*;
import android.view.Surface;
import android.view.InputEvent;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.KeyCharacterMap;
import android.view.MotionEvent;
import tr.curu.peaqsender.WorkspaceProtocol;

/**
 * Runs only in the user's authorized ADB shell session, not with root.
 * Without arguments it serves one workspace session and exits. With "persist" it releases its displays when a
 * session ends and waits (polling the app's provider once a second) for the next one, until the app requests shutdown.
 */
public final class WorkspaceHelper {
    private final VirtualDisplay[] displays=new VirtualDisplay[2];
    private final Surface[] surfaces=new Surface[2];
    private final Handler main=new Handler(Looper.getMainLooper());
    private Context context;private volatile IBinder bridge;private IBinder lastBridge;
    private volatile boolean inSession,exiting;
    private boolean persistent,waitingLogged,dexDesktop,bRightOfA;
    private Object activityManager,provider;
    private java.lang.reflect.Method providerCall;
    private AttributionSource attribution;
    private final IBinder providerToken=new Binder();
    private int clientUid;
    private Object inputManager;
    private java.lang.reflect.Method inject,setDisplay;
    private final long[] downTime=new long[2],mouseDown=new long[2],keyDown=new long[2];
    private java.lang.reflect.Method setActionButton;
    /** Keys that would act on the phone itself (power, home, recents, volume, assistants, Meta) are never injected. */
    private static boolean systemKey(int code) {
        switch(code) {
            case KeyEvent.KEYCODE_POWER: case KeyEvent.KEYCODE_HOME: case KeyEvent.KEYCODE_APP_SWITCH:
            case KeyEvent.KEYCODE_VOLUME_UP: case KeyEvent.KEYCODE_VOLUME_DOWN: case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_CAMERA: case KeyEvent.KEYCODE_SLEEP: case KeyEvent.KEYCODE_WAKEUP:
            case KeyEvent.KEYCODE_ASSIST: case KeyEvent.KEYCODE_VOICE_ASSIST: case KeyEvent.KEYCODE_SEARCH:
            case KeyEvent.KEYCODE_CALL: case KeyEvent.KEYCODE_ENDCALL: case KeyEvent.KEYCODE_NOTIFICATION:
            case KeyEvent.KEYCODE_META_LEFT: case KeyEvent.KEYCODE_META_RIGHT: case KeyEvent.KEYCODE_SYSRQ:
            case KeyEvent.KEYCODE_BRIGHTNESS_UP: case KeyEvent.KEYCODE_BRIGHTNESS_DOWN: case KeyEvent.KEYCODE_ALL_APPS:
            case KeyEvent.KEYCODE_LOCK: case KeyEvent.KEYCODE_SCREENSHOT: case KeyEvent.KEYCODE_SETTINGS:
                return true;
            default: return code<=KeyEvent.KEYCODE_UNKNOWN || code>KeyEvent.getMaxKeyCode();
        }
    }
    private boolean mouse(int channel,int action,float x,float y,int buttons,int actionButton,float vscroll,float hscroll)throws Exception {
        long now=SystemClock.uptimeMillis();
        if(action==MotionEvent.ACTION_DOWN)mouseDown[channel]=now;
        long down=action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_MOVE||action==MotionEvent.ACTION_UP
            ||action==MotionEvent.ACTION_BUTTON_PRESS||action==MotionEvent.ACTION_BUTTON_RELEASE?mouseDown[channel]:now;
        if(down==0)down=now;
        MotionEvent.PointerProperties[] properties={new MotionEvent.PointerProperties()};
        properties[0].id=0;properties[0].toolType=MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords[] coords={new MotionEvent.PointerCoords()};
        coords[0].x=x;coords[0].y=y;coords[0].pressure=buttons!=0?1f:0f;coords[0].size=1f;
        if(action==MotionEvent.ACTION_SCROLL){coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL,vscroll);coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL,hscroll);}
        MotionEvent event=MotionEvent.obtain(down,now,action,1,properties,coords,0,buttons,1f,1f,0,0,InputDevice.SOURCE_MOUSE,0);
        try {
            if(actionButton!=0 && setActionButton!=null)setActionButton.invoke(event,actionButton);
            return inject(event,channel);
        } finally {event.recycle();if(action==MotionEvent.ACTION_UP)mouseDown[channel]=0;}
    }
    private boolean keyEvent(int channel,int action,int code,int meta,int repeat,int deviceId,int scanCode)throws Exception {
        long now=SystemClock.uptimeMillis();
        if(action==KeyEvent.ACTION_DOWN && repeat==0)keyDown[channel]=now;
        long down=keyDown[channel]!=0?keyDown[channel]:now;
        KeyEvent event=new KeyEvent(down,now,action,code,repeat,meta,deviceId,scanCode,0,InputDevice.SOURCE_KEYBOARD);
        return inject(event,channel);
    }
    private static void say(String line){System.out.println(line);System.out.flush();}
    private boolean inject(InputEvent event,int channel)throws Exception {
        if(channel<0 || channel>1 || !inSession || displays[channel]==null)throw new IllegalArgumentException("Invalid workspace");
        setDisplay.invoke(event,displays[channel].getDisplay().getDisplayId());
        return (Boolean)inject.invoke(inputManager,event,0);
    }
    private boolean key(int channel,int code)throws Exception {
        long now=SystemClock.uptimeMillis();boolean ok=inject(new KeyEvent(now,now,KeyEvent.ACTION_DOWN,code,0),channel);
        return inject(new KeyEvent(now,now,KeyEvent.ACTION_UP,code,0),channel)&&ok;
    }
    private final IBinder lifetime=new Binder(){
        @Override protected boolean onTransact(int code,Parcel data,Parcel reply,int flags)throws RemoteException {
            if(Binder.getCallingUid()!=clientUid)throw new SecurityException("Workspace app only");
            data.enforceInterface(WorkspaceProtocol.INPUT_DESCRIPTOR);
            int channel=data.readInt();
            if(channel<0 || channel>1 || !inSession)throw new IllegalArgumentException("Invalid workspace input");
            try {
                boolean accepted;
                if(code==WorkspaceProtocol.POINTER) {
                    int action=data.readInt();float x=data.readFloat(),y=data.readFloat();
                    if((action!=0 && action!=1 && action!=2) || !Float.isFinite(x) || !Float.isFinite(y)
                        || x<0 || x>=1920 || y<0 || y>=1080)throw new IllegalArgumentException("Invalid pointer");
                    long now=SystemClock.uptimeMillis();if(action==0)downTime[channel]=now;
                    if(downTime[channel]==0)throw new IllegalStateException("Pointer down required");
                    MotionEvent event=MotionEvent.obtain(downTime[channel],now,action,x,y,0);event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
                    try {accepted=inject(event,channel);}finally {event.recycle();if(action==1)downTime[channel]=0;}
                } else if(code==WorkspaceProtocol.KEY) {
                    int keyCode=data.readInt();
                    if(keyCode!=KeyEvent.KEYCODE_BACK && keyCode!=KeyEvent.KEYCODE_ENTER && keyCode!=KeyEvent.KEYCODE_DEL
                        && keyCode!=KeyEvent.KEYCODE_TAB)throw new IllegalArgumentException("Unsupported workspace key");
                    accepted=key(channel,keyCode);
                } else if(code==WorkspaceProtocol.TEXT) {
                    String text=data.readString();
                    if(text==null || text.length()>512)throw new IllegalArgumentException("Text length");
                    KeyEvent[] events=KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray());
                    if(events==null)throw new IllegalArgumentException("Characters not supported by virtual keyboard");
                    accepted=true;for(KeyEvent event:events)accepted=inject(event,channel)&&accepted;
                } else if(code==WorkspaceProtocol.MOUSE) {
                    int action=data.readInt();float x=data.readFloat(),y=data.readFloat();
                    int buttons=data.readInt(),actionButton=data.readInt();float vscroll=data.readFloat(),hscroll=data.readFloat();
                    boolean allowed=action==MotionEvent.ACTION_DOWN||action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_MOVE
                        ||action==MotionEvent.ACTION_HOVER_MOVE||action==MotionEvent.ACTION_HOVER_ENTER||action==MotionEvent.ACTION_HOVER_EXIT
                        ||action==MotionEvent.ACTION_SCROLL||action==MotionEvent.ACTION_BUTTON_PRESS||action==MotionEvent.ACTION_BUTTON_RELEASE;
                    if(!allowed || !Float.isFinite(x) || !Float.isFinite(y) || x<0 || x>=1920 || y<0 || y>=1080
                        || !Float.isFinite(vscroll) || !Float.isFinite(hscroll) || Math.abs(vscroll)>20 || Math.abs(hscroll)>20
                        || (buttons&~0x7f)!=0)throw new IllegalArgumentException("Invalid mouse");
                    accepted=mouse(channel,action,x,y,buttons,actionButton,vscroll,hscroll);
                } else if(code==WorkspaceProtocol.KEY_EVENT) {
                    int action=data.readInt(),keyCode=data.readInt(),meta=data.readInt(),repeat=data.readInt(),deviceId=data.readInt(),scanCode=data.readInt();
                    if((action!=KeyEvent.ACTION_DOWN && action!=KeyEvent.ACTION_UP) || repeat<0 || systemKey(keyCode))
                        throw new IllegalArgumentException("Unsupported workspace key");
                    accepted=keyEvent(channel,action,keyCode,meta,repeat,deviceId,scanCode);
                } else if(code==WorkspaceProtocol.PHONE_SCREEN) {
                    accepted=setPhoneScreen(data.readInt()!=0);
                } else return super.onTransact(code,data,reply,flags);
                reply.writeNoException();reply.writeInt(accepted?1:0);return true;
            } catch(Exception error){throw new IllegalStateException("Workspace input failed: "+error.getClass().getSimpleName());}
        }
    };
    private volatile boolean phoneScreenOff;
    // 0.74 window restore: when the panels go away Android moves their windows to the phone display and DeX brings back
    // only some of them. The components on each panel are noted before release; RESTORE_DELAY_MS after the next session
    // starts, a noted app still on the phone display (0) moves back to its panel. Notes older than RESTORE_WINDOW_MS are dropped.
    static final long RESTORE_DELAY_MS=4_000, RESTORE_WINDOW_MS=10*60_000;
    private final java.util.List<java.util.Set<String>> remembered=java.util.Arrays.asList(new java.util.HashSet<>(),new java.util.HashSet<>());
    private long rememberedAt;
    private static final java.util.regex.Pattern ROOT=java.util.regex.Pattern.compile("RootTask id=(\\d+) .*displayId=(\\d+)"),
        TASK=java.util.regex.Pattern.compile("^\\s+taskId=\\d+: ([^ ]+/[^ ]+) ");
    /** Root tasks as {rootId, displayId, component} from 'am stack list'. */
    static java.util.List<String[]> rootTasks(java.io.BufferedReader in) throws java.io.IOException {
        java.util.List<String[]> out=new java.util.ArrayList<>(); String root=null,display=null;
        for(String line;(line=in.readLine())!=null;) {
            java.util.regex.Matcher m=ROOT.matcher(line);
            if(m.find()){root=m.group(1);display=m.group(2);continue;}
            m=TASK.matcher(line);
            if(m.find() && root!=null){out.add(new String[]{root,display,m.group(1)});root=null;} // first (top) task of the root
        }
        return out;
    }
    private java.util.List<String[]> rootTasks() {
        try {
            java.lang.Process process=new ProcessBuilder("am","stack","list").redirectErrorStream(true).start();
            try(java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()))){return rootTasks(in);}
        } catch(Exception error){say("WINDOWS list failed "+error);return java.util.Collections.emptyList();}
    }
    private void rememberWindows() {
        if(displays[0]==null || displays[1]==null)return;
        String a=String.valueOf(displays[0].getDisplay().getDisplayId()),b=String.valueOf(displays[1].getDisplay().getDisplayId());
        remembered.get(0).clear();remembered.get(1).clear();
        for(String[] task:rootTasks()) {
            if(task[2].startsWith("com.sec.android.app.launcher/"))continue; // DeX desktop itself
            if(task[1].equals(a))remembered.get(0).add(task[2]); else if(task[1].equals(b))remembered.get(1).add(task[2]);
        }
        rememberedAt=SystemClock.uptimeMillis();
        say("WINDOWS noted A="+remembered.get(0).size()+" B="+remembered.get(1).size());
    }
    private void restoreWindows() {
        if(!inSession || remembered.get(0).isEmpty()&&remembered.get(1).isEmpty())return;
        if(SystemClock.uptimeMillis()-rememberedAt>RESTORE_WINDOW_MS){remembered.get(0).clear();remembered.get(1).clear();return;}
        int moved=0;
        for(String[] task:rootTasks()) {
            if(!task[1].equals("0"))continue;
            for(int i=0;i<2;i++) if(remembered.get(i).contains(task[2])) {
                try {
                    new ProcessBuilder("am","display","move-stack",task[0],String.valueOf(displays[i].getDisplay().getDisplayId())).redirectErrorStream(true).start().waitFor();
                    moved++;
                } catch(Exception error){say("WINDOWS move failed "+error);}
                break;
            }
        }
        remembered.get(0).clear();remembered.get(1).clear();
        say("WINDOWS restored "+moved);
    }
    // 0.74 automatic phone panel: during a session the panel goes dark after SCREEN_IDLE_MS without a touch on the
    // phone's touchscreen and comes back on the next touch (getevent ABS_MT_TRACKING_ID; mouse/keyboard do not count).
    static final long SCREEN_IDLE_MS=30_000, SCREEN_CHECK_MS=2_000;
    private volatile long lastPhoneTouch=SystemClock.uptimeMillis();
    private void screenTick() {
        if(!inSession) return;
        if(!phoneScreenOff && SystemClock.uptimeMillis()-lastPhoneTouch>=SCREEN_IDLE_MS) setPhoneScreen(false);
        main.postDelayed(this::screenTick,SCREEN_CHECK_MS);
    }
    // 0.75 stuck recents: on a panel display One UI's recents controller ends ~0.4 s after the overview opens, so the
    // taskbar toggle cannot close it ("no controller found"). When the launcher logs a toggle while the overview is
    // resumed on one of our panels and the overview is still there RECENTS_GRACE_MS later, its root task is removed
    // (verified 2026-11-29: launcher keeps running, the next toggle opens recents again). Depends on One UI log text.
    static final long RECENTS_GRACE_MS=800;
    static final java.util.regex.Pattern OVERVIEW_TOGGLE=java.util.regex.Pattern.compile("isOverviewResumed\\[(\\d+)\\]=true");
    private void watchRecents() {
        Thread watcher=new Thread(()->{
            try {
                java.lang.Process process=new ProcessBuilder("logcat","-T","1","-v","brief","-s","HoneySpace.OverviewEventHandler:I").redirectErrorStream(true).start();
                java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()));
                for(String line;(line=in.readLine())!=null;) {
                    java.util.regex.Matcher m=OVERVIEW_TOGGLE.matcher(line);
                    if(!m.find())continue;
                    String display=m.group(1);
                    main.postDelayed(()->new Thread(()->closeStuckRecents(display),"peaq-recents").start(),RECENTS_GRACE_MS);
                }
                say("RECENTS watcher ended");
            } catch(Exception error){say("RECENTS watcher failed "+error);}
        },"peaq-recents-log");
        watcher.setDaemon(true); watcher.start();
    }
    private void closeStuckRecents(String display) {
        if(!inSession)return;
        boolean ours=false;
        for(VirtualDisplay d:displays) if(d!=null && String.valueOf(d.getDisplay().getDisplayId()).equals(display)) ours=true;
        if(!ours)return;
        for(String[] task:rootTasks()) {
            if(!task[1].equals(display) || !task[2].endsWith("/com.android.quickstep.RecentsActivity"))continue;
            try {
                new ProcessBuilder("am","stack","remove",task[0]).redirectErrorStream(true).start().waitFor();
                say("RECENTS closed on "+display);
            } catch(Exception error){say("RECENTS close failed "+error);}
        }
    }
    /** Watches the touchscreen; any new contact wakes the dark panel. Runs for the helper's lifetime. */
    private void watchTouches() {
        Thread watcher=new Thread(()->{
            try {
                java.lang.Process process=new ProcessBuilder("getevent","-l","-q").redirectErrorStream(true).start();
                java.io.BufferedReader in=new java.io.BufferedReader(new java.io.InputStreamReader(process.getInputStream()));
                for(String line;(line=in.readLine())!=null;) {
                    if(!line.contains("ABS_MT_TRACKING_ID") || line.endsWith("ffffffff")) continue; // contact start only
                    lastPhoneTouch=SystemClock.uptimeMillis();
                    if(phoneScreenOff) main.post(()->{if(phoneScreenOff)setPhoneScreen(true);});
                }
                say("TOUCH watcher ended");
            } catch(Exception error){say("TOUCH watcher failed "+error);}
        },"peaq-touch");
        watcher.setDaemon(true); watcher.start();
    }
    /**
     * Built-in display panel power via SurfaceControl (as scrcpy --turn-screen-off): the device stays awake and unlocked,
     * so the DeX workspaces keep running. The power button still works normally.
     */
    private boolean setPhoneScreen(boolean on) {
        try {
            Class<?> sc=Class.forName("android.view.SurfaceControl");
            long[] ids=(long[])sc.getMethod("getPhysicalDisplayIds").invoke(null);
            boolean done=false;
            for(long id:ids) {
                IBinder token=(IBinder)sc.getMethod("getPhysicalDisplayToken",long.class).invoke(null,id);
                if(token==null)continue;
                sc.getMethod("setDisplayPowerMode",IBinder.class,int.class).invoke(null,token,on?2:0); // POWER_MODE_NORMAL / OFF
                done=true;
            }
            phoneScreenOff=!on && done;
            say("PHONE_SCREEN "+(on?"ON":"OFF")+(done?"":" (no display)"));
            return done;
        } catch(Exception error){say("PHONE_SCREEN failed "+error);return false;}
    }
    private Parcel request(){Parcel data=Parcel.obtain();data.writeInterfaceToken(WorkspaceProtocol.DESCRIPTOR);return data;}
    private static int flag(String name)throws Exception{return DisplayManager.class.getDeclaredField(name).getInt(null);}

    private void acquireProvider()throws Exception {
        Class<?> managerInterface=Class.forName("android.app.IActivityManager");
        Object holder=managerInterface.getMethod("getContentProviderExternal",String.class,int.class,IBinder.class,String.class)
            .invoke(activityManager,"tr.curu.peaqsender.workspaces",0,providerToken,"peaq-workspaces");
        if(holder==null)throw new IllegalStateException("Workspace provider missing");
        provider=holder.getClass().getField("provider").get(holder);
        providerCall=Class.forName("android.content.IContentProvider")
            .getMethod("call",AttributionSource.class,String.class,String.class,String.class,Bundle.class);
    }
    /** Calls the app's provider; a dead provider (app reinstalled or killed) is acquired again once. */
    private Bundle callProvider(String method)throws Exception {
        for(int attempt=0;;attempt++) {
            try {
                if(provider==null)acquireProvider();
                return (Bundle)providerCall.invoke(provider,attribution,"tr.curu.peaqsender.workspaces",method,null,new Bundle());
            } catch(java.lang.reflect.InvocationTargetException error) {
                Throwable cause=error.getCause();
                if(attempt>0 || !(cause instanceof DeadObjectException))throw error;
                provider=null;
            }
        }
    }
    private void poll() {
        if(exiting || inSession)return;
        try {
            Bundle result=callProvider(WorkspaceProtocol.WAIT);
            if(result!=null && result.getBoolean(WorkspaceProtocol.EXTRA_SHUTDOWN)){exit("SHUTDOWN requested");return;}
            IBinder next=result==null?null:result.getBinder(WorkspaceProtocol.EXTRA_BRIDGE);
            if(next!=null && next!=lastBridge){startSession(next);return;}
            if(!waitingLogged){say("WAITING");waitingLogged=true;}
        } catch(Exception error){
            if(!waitingLogged){say("WAITING provider unavailable: "+error.getClass().getSimpleName());waitingLogged=true;}
            provider=null;
        }
        main.postDelayed(this::poll,1000);
    }
    private void startSession(IBinder binder) {
        lastBridge=binder;bridge=binder;inSession=true;waitingLogged=false;downTime[0]=downTime[1]=0;
        try {
            binder.linkToDeath(()->main.post(()->{if(bridge==binder)endSession(false);}),0);
            Parcel data=request(),reply=Parcel.obtain();
            try {
                binder.transact(WorkspaceProtocol.SURFACES,data,reply,0);reply.readException();
                if(reply.readInt()!=2)throw new IllegalStateException("Expected two surfaces");
                for(int i=0;i<2;i++)surfaces[i]=Surface.CREATOR.createFromParcel(reply);
            } finally {data.recycle();reply.recycle();}
            // dex: Android 17 / One UI masaüstü ekranı. ALLOWS_CONTENT_MODE_SWITCH (1<<17) + TRUSTED, SHOULD_SHOW_SYSTEM_DECORATIONS
            // ve OWN_CONTENT_ONLY yok: DisplayContent.allowContentModeSwitch → DeX başlatıcısı ve görev çubuğu, ekran yerleşimine
            // (DisplayTopologyCoordinator) katılım → Bluetooth fare ekranlar arasında doğal geçer (2026-11-28 DexProbe ile doğrulandı).
            int flags=dexDesktop
                ?DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|flag("VIRTUAL_DISPLAY_FLAG_TRUSTED")|(1<<17)
                    |flag("VIRTUAL_DISPLAY_FLAG_SUPPORTS_TOUCH")   // girdi viewport'u (touch=VIRTUAL) → fare imleci çizilir
                :DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
                    |DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION|flag("VIRTUAL_DISPLAY_FLAG_TRUSTED");
            int dpi=dexDesktop?160:240;
            DisplayManager manager=context.getSystemService(DisplayManager.class);
            for(int i=0;i<2;i++) {
                displays[i]=manager.createVirtualDisplay("PEAQ Workspace "+(i==0?"A":"B"),1920,1080,dpi,surfaces[i],flags);
                if(displays[i]==null)throw new IllegalStateException("Display creation failed");
            }
            data=request();reply=Parcel.obtain();
            try {
                data.writeInt(displays[0].getDisplay().getDisplayId());data.writeInt(displays[1].getDisplay().getDisplayId());
                data.writeStrongBinder(lifetime);
                binder.transact(WorkspaceProtocol.DISPLAYS,data,reply,0);reply.readException();
            } finally {data.recycle();reply.recycle();}
            if(dexDesktop)main.postDelayed(()->arrangeSideBySide(manager),1500);
            say("READY "+displays[0].getDisplay().getDisplayId()+" "+displays[1].getDisplay().getDisplayId());
            lastPhoneTouch=SystemClock.uptimeMillis(); main.postDelayed(this::screenTick,SCREEN_CHECK_MS);
            main.postDelayed(this::restoreWindows,RESTORE_DELAY_MS);
            main.postDelayed(this::heartbeat,500);
        } catch(Exception error){say("FAILED "+error);endSession(true);}
    }
    /**
     * dex: B'yi A'nın soluna (ya da 'ab' ile sağına) koyup yerleşimi yeniden gönderir. Sistem B'yi A'nın soluna ekliyor ve girdi tarafına giden
     * grafik ikinci ekranı kaçırabiliyor (2026-11-28 gözlendi: AdjacentDisplays []); yeniden göndermek fareyi A→B geçirir.
     */
    private void arrangeSideBySide(DisplayManager manager) {
        if(!inSession || displays[0]==null || displays[1]==null)return;
        try {
            Object topology=DisplayManager.class.getMethod("getDisplayTopology").invoke(manager);
            Object copy=topology.getClass().getMethod("copy").invoke(topology);
            Object root=copy.getClass().getMethod("getRoot").invoke(copy);
            java.lang.reflect.Method find=copy.getClass().getDeclaredMethod("findDisplay",int.class,root.getClass());find.setAccessible(true);
            Object node=find.invoke(null,displays[1].getDisplay().getDisplayId(),root);
            if(node==null){say("TOPOLOGY B missing");return;}
            java.lang.reflect.Field position=node.getClass().getDeclaredField("mPosition");position.setAccessible(true);position.setInt(node,bRightOfA?2:0); // varsayılan: B solda (kullanıcının masası, 2026-11-28); 'ab' argümanı B'yi sağa koyar
            java.lang.reflect.Field offset=node.getClass().getDeclaredField("mOffset");offset.setAccessible(true);offset.setFloat(node,0f);
            DisplayManager.class.getMethod("setDisplayTopology",topology.getClass()).invoke(manager,copy);
            say(bRightOfA?"TOPOLOGY A|B":"TOPOLOGY B|A");
        } catch(Exception error){say("TOPOLOGY failed "+error);}
    }
    private void heartbeat() {
        if(!inSession)return;
        IBinder current=bridge;
        Parcel data=request(),reply=Parcel.obtain();
        try {
            current.transact(WorkspaceProtocol.ACTIVE,data,reply,0);reply.readException();
            if(reply.readInt()==0){endSession(true);return;}
            main.postDelayed(this::heartbeat,500);
        } catch(Exception error){endSession(false);}
        finally {data.recycle();reply.recycle();}
    }
    /** Releases this session's displays; a persistent helper then waits for the next session. */
    private void endSession(boolean notify) {
        if(!inSession)return;inSession=false;
        if(phoneScreenOff)setPhoneScreen(true); // never leave the phone dark without workspaces
        rememberWindows();
        for(int i=0;i<2;i++){if(displays[i]!=null)displays[i].release();displays[i]=null;if(surfaces[i]!=null)surfaces[i].release();surfaces[i]=null;}
        IBinder ended=bridge;bridge=null;
        if(notify && ended!=null) {
            Parcel data=request(),reply=Parcel.obtain();
            try {ended.transact(WorkspaceProtocol.CLOSED,data,reply,0);reply.readException();}catch(Exception ignored){}
            finally {data.recycle();reply.recycle();}
        }
        say("CLOSED");
        if(!persistent || exiting){exit(null);return;}
        main.postDelayed(this::poll,1000);
    }
    private void exit(String reason) {
        exiting=true;
        if(inSession)endSession(true);
        if(activityManager!=null)try {
            Class.forName("android.app.IActivityManager").getMethod("removeContentProviderExternalAsUser",String.class,IBinder.class,int.class)
                .invoke(activityManager,"tr.curu.peaqsender.workspaces",providerToken,0);
        }catch(Exception ignored){}
        if(phoneScreenOff)setPhoneScreen(true);
        if(reason!=null)say(reason);
        say("EXIT");System.exit(0);
    }
    public static void main(String[] args) {
        try {runMain(java.util.Arrays.asList(args).contains("persist"),java.util.Arrays.asList(args).contains("dex"),java.util.Arrays.asList(args).contains("ab"));}catch(Throwable error){error.printStackTrace(System.out);System.out.flush();System.exit(1);}
    }
    private static void runMain(boolean persistent,boolean dex,boolean ab)throws Exception {
        say("BOOT uid="+android.os.Process.myUid()+(persistent?" persist":"")+(dex?" dex":""));
        if(android.os.Process.myUid()!=2000)throw new SecurityException("Run from authorized adb shell");
        Looper.prepareMainLooper();
        say("LOOPER ready");
        Class<?> activityThread=Class.forName("android.app.ActivityThread");
        say("THREAD class");
        java.lang.reflect.Constructor<?> constructor=activityThread.getDeclaredConstructor();constructor.setAccessible(true);
        Object thread=constructor.newInstance();
        say("THREAD instance");
        java.lang.reflect.Field current=activityThread.getDeclaredField("sCurrentActivityThread");current.setAccessible(true);current.set(null,thread);
        java.lang.reflect.Field systemThread=activityThread.getDeclaredField("mSystemThread");systemThread.setAccessible(true);systemThread.setBoolean(thread,true);
        Class<?> configuration=Class.forName("android.app.ConfigurationController");
        java.lang.reflect.Constructor<?> configConstructor=configuration.getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));
        configConstructor.setAccessible(true);
        java.lang.reflect.Field configField=activityThread.getDeclaredField("mConfigurationController");configField.setAccessible(true);configField.set(thread,configConstructor.newInstance(thread));
        Class<?> bindClass=Class.forName("android.app.ActivityThread$AppBindData");
        java.lang.reflect.Constructor<?> bindConstructor=bindClass.getDeclaredConstructor();bindConstructor.setAccessible(true);
        Object bound=bindConstructor.newInstance();ApplicationInfo info=new ApplicationInfo();info.packageName="com.android.shell";info.uid=2000;info.targetSdkVersion=Build.VERSION.SDK_INT;
        java.lang.reflect.Field infoField=bindClass.getDeclaredField("appInfo");infoField.setAccessible(true);infoField.set(bound,info);
        java.lang.reflect.Field boundField=activityThread.getDeclaredField("mBoundApplication");boundField.setAccessible(true);boundField.set(thread,bound);
        Context system=(Context)thread.getClass().getMethod("getSystemContext").invoke(thread);
        say("CONTEXT ready");
        WorkspaceHelper helper=new WorkspaceHelper();helper.persistent=persistent;helper.dexDesktop=dex;helper.bRightOfA=ab;
        helper.context=system.createPackageContext("com.android.shell",0);
        helper.clientUid=helper.context.getPackageManager().getApplicationInfo("tr.curu.peaqsender",0).uid;
        Class<?> inputGlobal=Class.forName("android.hardware.input.InputManagerGlobal");
        helper.inputManager=inputGlobal.getMethod("getInstance").invoke(null);
        helper.inject=inputGlobal.getMethod("injectInputEvent",InputEvent.class,int.class);
        helper.setDisplay=InputEvent.class.getDeclaredMethod("setDisplayId",int.class);helper.setDisplay.setAccessible(true);
        try{helper.setActionButton=MotionEvent.class.getDeclaredMethod("setActionButton",int.class);helper.setActionButton.setAccessible(true);}
        catch(Exception missing){say("NOTE setActionButton unavailable");}
        java.lang.reflect.Field applicationField=activityThread.getDeclaredField("mInitialApplication");applicationField.setAccessible(true);
        applicationField.set(thread,Instrumentation.newApplication(Application.class,helper.context));
        helper.activityManager=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        helper.attribution=new AttributionSource.Builder(2000).setPackageName("com.android.shell").build();
        helper.watchTouches(); helper.watchRecents();
        if(persistent) helper.main.post(helper::poll);
        else {
            Bundle result=helper.callProvider(WorkspaceProtocol.BRIDGE);
            IBinder bridge=result.getBinder(WorkspaceProtocol.EXTRA_BRIDGE);
            if(bridge==null)throw new IllegalStateException("Workspace bridge unavailable");
            helper.startSession(bridge);
        }
        Looper.loop();
    }
}

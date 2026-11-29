package tr.curu.dexprobe;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Deneme: DeX/masaüstü ve ekran yerleşimine (topology) katılan sanal ekran açılabiliyor mu?
 * Kullanım (adb shell): CLASSPATH=/data/local/tmp/dexprobe.jar app_process / tr.curu.dexprobe.DexProbe <adet> <sn> [ekbayrak]
 * Bayraklar: PUBLIC | TRUSTED | ALLOWS_CONTENT_MODE_SWITCH (1<<17) [+ ekbayrak, ondalık].
 * Görüntü ImageReader'a gider ve atılır; panel/USB yok. Süre dolunca ekranlar kapanır.
 */
public final class DexProbe {
    static void say(String s){System.out.println(s);System.out.flush();}

    public static void main(String[] args) throws Exception {
        int count=args.length>0?Integer.parseInt(args[0]):1;
        int seconds=args.length>1?Integer.parseInt(args[1]):60;
        int extra=args.length>2?Integer.parseInt(args[2]):0;
        if(android.os.Process.myUid()!=2000)throw new SecurityException("adb shell ile çalıştır");
        Looper.prepareMainLooper();
        Class<?> at=Class.forName("android.app.ActivityThread");
        java.lang.reflect.Constructor<?> c=at.getDeclaredConstructor();c.setAccessible(true);
        Object thread=c.newInstance();
        java.lang.reflect.Field cur=at.getDeclaredField("sCurrentActivityThread");cur.setAccessible(true);cur.set(null,thread);
        java.lang.reflect.Field sys=at.getDeclaredField("mSystemThread");sys.setAccessible(true);sys.setBoolean(thread,true);
        Class<?> cc=Class.forName("android.app.ConfigurationController");
        java.lang.reflect.Constructor<?> ccc=cc.getDeclaredConstructor(Class.forName("android.app.ActivityThreadInternal"));ccc.setAccessible(true);
        java.lang.reflect.Field cf=at.getDeclaredField("mConfigurationController");cf.setAccessible(true);cf.set(thread,ccc.newInstance(thread));
        Class<?> bc=Class.forName("android.app.ActivityThread$AppBindData");
        java.lang.reflect.Constructor<?> bcc=bc.getDeclaredConstructor();bcc.setAccessible(true);
        Object bound=bcc.newInstance();ApplicationInfo info=new ApplicationInfo();info.packageName="com.android.shell";info.uid=2000;info.targetSdkVersion=Build.VERSION.SDK_INT;
        java.lang.reflect.Field inf=bc.getDeclaredField("appInfo");inf.setAccessible(true);inf.set(bound,info);
        java.lang.reflect.Field bf=at.getDeclaredField("mBoundApplication");bf.setAccessible(true);bf.set(thread,bound);
        Context system=(Context)thread.getClass().getMethod("getSystemContext").invoke(thread);
        Context ctx=system.createPackageContext("com.android.shell",0);
        java.lang.reflect.Field af=at.getDeclaredField("mInitialApplication");af.setAccessible(true);
        af.set(thread,Instrumentation.newApplication(Application.class,ctx));

        int trusted=DisplayManager.class.getDeclaredField("VIRTUAL_DISPLAY_FLAG_TRUSTED").getInt(null);
        int flags=DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC|trusted|(1<<17)|extra;
        say("FLAGS "+flags+" (0x"+Integer.toHexString(flags)+")");
        DisplayManager dm=ctx.getSystemService(DisplayManager.class);
        Handler h=new Handler(Looper.getMainLooper());
        final VirtualDisplay[] vds=new VirtualDisplay[count];
        final ImageReader[] readers=new ImageReader[count];
        final long[] frames=new long[count];
        for(int i=0;i<count;i++){
            final int k=i;
            readers[i]=ImageReader.newInstance(1920,1080,PixelFormat.RGBA_8888,3);
            readers[i].setOnImageAvailableListener(r->{Image im=r.acquireLatestImage();if(im!=null){frames[k]++;im.close();}},h);
            vds[i]=dm.createVirtualDisplay("PEAQ DeX "+(char)('A'+i),1920,1080,160,readers[i].getSurface(),flags);
            say("DISPLAY "+(char)('A'+i)+" id="+vds[i].getDisplay().getDisplayId()+" displayFlags=0x"+Integer.toHexString(vds[i].getDisplay().getFlags()));
        }
        h.postDelayed(()->{
            for(int i=0;i<count;i++){say("FRAMES "+(char)('A'+i)+"="+frames[i]);vds[i].release();readers[i].close();}
            say("EXIT");System.exit(0);
        },seconds*1000L);
        Looper.loop();
    }
}

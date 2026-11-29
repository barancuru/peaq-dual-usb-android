package tr.curu.dexprobe;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Looper;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Ekran yerleşimini (topology) okur; verilen ekranı köke göre sağa/sola koyup yeniden gönderir.
 * Kullanım: CLASSPATH=... app_process / tr.curu.dexprobe.TopoTool [<ekranId> <left|right|top|bottom>]
 * Argümansız: yalnız yazdırır.
 */
public final class TopoTool {
    static void say(String s){System.out.println(s);System.out.flush();}
    public static void main(String[] args) throws Exception {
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

        DisplayManager dm=ctx.getSystemService(DisplayManager.class);
        Object topo=DisplayManager.class.getMethod("getDisplayTopology").invoke(dm);
        say("ONCE "+topo);
        if(args.length<2){System.exit(0);}
        Object copy=topo.getClass().getMethod("copy").invoke(topo);
        Object root=copy.getClass().getMethod("getRoot").invoke(copy);
        Method find=copy.getClass().getDeclaredMethod("findDisplay",int.class,root.getClass());find.setAccessible(true);
        Object node=find.invoke(null,Integer.parseInt(args[0]),root);
        if(node==null)throw new IllegalArgumentException("ekran yok: "+args[0]);
        String[] names={"left","top","right","bottom"};int pos=java.util.Arrays.asList(names).indexOf(args[1]);
        if(pos<0)throw new IllegalArgumentException("konum: left|top|right|bottom");
        Field fp=node.getClass().getDeclaredField("mPosition");fp.setAccessible(true);fp.setInt(node,pos);
        Field fo=node.getClass().getDeclaredField("mOffset");fo.setAccessible(true);fo.setFloat(node,0f);
        DisplayManager.class.getMethod("setDisplayTopology",topo.getClass()).invoke(dm,copy);
        Thread.sleep(500);
        say("SONRA "+DisplayManager.class.getMethod("getDisplayTopology").invoke(dm));
        System.exit(0);
    }
}

package tr.curu.peaqsender;

import android.content.ComponentName;
import android.content.Context;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.os.Binder;
import android.os.IBinder;
import java.util.function.Consumer;
import rikka.shizuku.Shizuku;

/**
 * 0.81: starts the shell helper through Shizuku, which the phone starts by itself over its own Wireless debugging.
 * Termux's adb cannot reach this phone's adbd on One UI 9 / Android 17, but Shizuku can, so no PC or Termux is needed.
 */
final class ShizukuHelperStarter {
    private ShizukuHelperStarter(){}
    static final int PERMISSION_REQUEST=61;
    // Same command as tools/deploy-dex.sh; the class name is assembled so pgrep never matches this shell itself.
    static final String COMMAND="P=peaqbridge; CLASS=\"tr.curu.$P.WorkspaceHelper\"; pgrep -f \"$CLASS\" >/dev/null || "
        +"{ CLASSPATH=/data/local/tmp/peaq-helper-dex.jar setsid nohup app_process / \"$CLASS\" persist dex "
        +"</dev/null >/data/local/tmp/peaq-helper.log 2>&1 & }";

    static boolean running(){try{return Shizuku.pingBinder();}catch(Throwable missing){return false;}}
    static boolean permitted(){return Shizuku.checkSelfPermission()==PackageManager.PERMISSION_GRANTED;}

    /** Binds a one-shot user service; its constructor launches the helper, then the service is removed. */
    static void start(Context context,Consumer<String> log) {
        Shizuku.UserServiceArgs args=new Shizuku.UserServiceArgs(new ComponentName(context.getPackageName(),Launch.class.getName()))
            .daemon(false).processNameSuffix("helperstart").tag("helperstart").version(81);
        Shizuku.bindUserService(args,new ServiceConnection(){
            @Override public void onServiceConnected(ComponentName name,IBinder binder) {
                log.accept("Shizuku helper'ı başlattı.\n");
                Shizuku.unbindUserService(args,this,true);
            }
            @Override public void onServiceDisconnected(ComponentName name){}
        });
    }

    /** Runs inside a Shizuku process as the shell user (UID 2000); the helper outlives it through setsid. */
    public static final class Launch extends Binder {
        public Launch() {
            try{Runtime.getRuntime().exec(new String[]{"sh","-c",COMMAND}).waitFor();}
            catch(Exception error){throw new IllegalStateException("helper launch failed",error);}
        }
        /** Shizuku removes a user service by sending this call; the process must end itself. */
        @Override protected boolean onTransact(int code,android.os.Parcel data,android.os.Parcel reply,int flags) throws android.os.RemoteException {
            if(code==rikka.shizuku.ShizukuApiConstants.USER_SERVICE_TRANSACTION_destroy)System.exit(0);
            return super.onTransact(code,data,reply,flags);
        }
    }
}

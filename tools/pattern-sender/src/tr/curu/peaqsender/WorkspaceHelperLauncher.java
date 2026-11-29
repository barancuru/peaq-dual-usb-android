package tr.curu.peaqsender;

import android.content.Context;
import android.content.Intent;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.Handler;
import android.os.Looper;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Starts the persistent shell helper without a PC: finds this phone's own Wireless debugging port by mDNS,
 * then asks Termux (RUN_COMMAND) to run the helper start script, which connects to localhost adb only.
 */
public final class WorkspaceHelperLauncher {
    public static final String TERMUX="com.termux",RUN_COMMAND_PERMISSION="com.termux.permission.RUN_COMMAND";
    static final String SCRIPT="/data/data/com.termux/files/home/peaq/peaq-helper-start.sh";
    private static final String SERVICE_TYPE="_adb-tls-connect._tcp";
    private WorkspaceHelperLauncher(){}

    /** Calls back on the main thread with the port, or -1 after a timeout or when no own-address service is found. */
    static void findOwnAdbPort(Context context,Consumer<Integer> done) {
        NsdManager nsd=context.getSystemService(NsdManager.class);
        Handler main=new Handler(Looper.getMainLooper());
        Set<String> own=ownAddresses();
        ArrayDeque<NsdServiceInfo> pending=new ArrayDeque<>();
        boolean[] finished={false},resolving={false};
        NsdManager.DiscoveryListener[] holder=new NsdManager.DiscoveryListener[1];
        Runnable[] next=new Runnable[1];
        Consumer<Integer> finish=port->main.post(()->{
            if(finished[0])return;finished[0]=true;
            try{nsd.stopServiceDiscovery(holder[0]);}catch(Exception ignored){}
            done.accept(port);
        });
        next[0]=()->{
            if(finished[0] || resolving[0] || pending.isEmpty())return;
            resolving[0]=true;
            nsd.resolveService(pending.poll(),new NsdManager.ResolveListener(){
                @Override public void onResolveFailed(NsdServiceInfo info,int error){main.post(()->{resolving[0]=false;next[0].run();});}
                @Override public void onServiceResolved(NsdServiceInfo info){main.post(()->{
                    resolving[0]=false;
                    InetAddress host=info.getHost();
                    if(host!=null && own.contains(host.getHostAddress()) && info.getPort()>0)finish.accept(info.getPort());
                    else next[0].run();
                });}
            });
        };
        holder[0]=new NsdManager.DiscoveryListener(){
            @Override public void onStartDiscoveryFailed(String type,int error){finish.accept(-1);}
            @Override public void onStopDiscoveryFailed(String type,int error){}
            @Override public void onDiscoveryStarted(String type){}
            @Override public void onDiscoveryStopped(String type){}
            @Override public void onServiceFound(NsdServiceInfo info){main.post(()->{pending.add(info);next[0].run();});}
            @Override public void onServiceLost(NsdServiceInfo info){}
        };
        nsd.discoverServices(SERVICE_TYPE,NsdManager.PROTOCOL_DNS_SD,holder[0]);
        main.postDelayed(()->finish.accept(-1),8000);
    }
    private static Set<String> ownAddresses() {
        Set<String> result=new HashSet<>();
        try {
            for(NetworkInterface face:Collections.list(NetworkInterface.getNetworkInterfaces()))
                for(InetAddress address:Collections.list(face.getInetAddresses()))result.add(address.getHostAddress());
        } catch(Exception ignored){}
        return result;
    }
    /** The Google Play build of Termux does not define RUN_COMMAND at all. */
    static boolean runCommandAvailable(Context context) {
        try {context.getPackageManager().getPermissionInfo(RUN_COMMAND_PERMISSION,0);return true;}
        catch(Exception missing){return false;}
    }
    /** Runs the Termux script in the background; Termux must allow external apps and this app must hold RUN_COMMAND. */
    static void runTermuxScript(Context context,int port) {
        Intent intent=new Intent("com.termux.RUN_COMMAND").setClassName(TERMUX,"com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH",SCRIPT)
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS",new String[]{Integer.toString(port)})
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND",true);
        context.startService(intent);
    }
}

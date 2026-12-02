package tr.curu.peaqsender;

import android.os.SystemClock;

/** App-process state shared between the provider (which the helper polls) and the control screen. */
public final class WorkspaceHelperControl {
    private WorkspaceHelperControl(){}
    static volatile boolean shutdownRequested;
    /** 0.80: the shutdown request is one-shot; the helper that reads it exits, so a helper started later is not sent away too. */
    static synchronized boolean takeShutdown(){boolean stop=shutdownRequested;shutdownRequested=false;return stop;}
    private static volatile long lastPoll;
    static void polled(){lastPoll=SystemClock.elapsedRealtime();}
    /** A persistent helper polls about once a second; three seconds of silence means none is waiting. */
    static boolean helperWaiting(){long last=lastPoll;return last!=0 && SystemClock.elapsedRealtime()-last<3000;}
}

package tr.curu.peaqsender;

import android.os.SystemClock;

/** App-process state shared between the provider (which the helper polls) and the control screen. */
public final class WorkspaceHelperControl {
    private WorkspaceHelperControl(){}
    static volatile boolean shutdownRequested;
    private static volatile long lastPoll;
    static void polled(){lastPoll=SystemClock.elapsedRealtime();}
    /** A persistent helper polls about once a second; three seconds of silence means none is waiting. */
    static boolean helperWaiting(){long last=lastPoll;return last!=0 && SystemClock.elapsedRealtime()-last<3000;}
}

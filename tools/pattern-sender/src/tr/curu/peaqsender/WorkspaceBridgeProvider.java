package tr.curu.peaqsender;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
/** Standard adb external-provider IPC, protected by DUMP and explicit caller UID. */
public final class WorkspaceBridgeProvider extends ContentProvider {
    @Override public boolean onCreate(){return true;}
    @Override public Bundle call(String method,String arg,Bundle extras) {
        if(Binder.getCallingUid()!=2000)throw new SecurityException("Authorized adb shell only");
        if(WorkspaceProtocol.WAIT.equals(method)) {
            WorkspaceHelperControl.polled();
            Bundle result=new Bundle();result.putBoolean(WorkspaceProtocol.EXTRA_SHUTDOWN,WorkspaceHelperControl.shutdownRequested);
            IBinder bridge=WorkspaceBridgeService.activeBridge();
            if(bridge!=null)result.putBinder(WorkspaceProtocol.EXTRA_BRIDGE,bridge);
            return result;
        }
        if(!WorkspaceProtocol.BRIDGE.equals(method))throw new IllegalArgumentException("Unsupported workspace call");
        IBinder bridge=WorkspaceBridgeService.activeBridge();
        if(bridge==null)throw new IllegalStateException("Open workspace controller first");
        Bundle result=new Bundle();result.putBinder("bridge",bridge);return result;
    }
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){return null;}
    @Override public String getType(Uri uri){return null;}
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException();}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException();}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException();}
}

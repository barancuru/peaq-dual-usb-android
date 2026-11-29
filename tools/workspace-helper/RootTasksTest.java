package tr.curu.peaqbridge;
import java.io.*; import java.util.*;
/** 'am stack list' ayrıştırması: kök görev, ekran ve en üst görevin bileşeni. */
public final class RootTasksTest {
    public static void main(String[] a) throws Exception {
        String sample="RootTask id=13252 bounds=[0,0][1920,1080] displayId=170 userId=0\n"
            +"  taskId=13246: com.sec.android.gallery3d/com.samsung.android.gallery.app.activity.GalleryActivity bounds=[1,2][3,4] userId=0 visible=true\n"
            +"RootTask id=13249 bounds=[0,0][1920,1080] displayId=170 userId=0\n"
            +"RootTask id=13251 bounds=[0,0][1920,1080] displayId=169 userId=0\n"
            +"  taskId=13235: com.sec.android.app.myfiles/com.sec.android.app.myfiles.ui.activity.MainActivity1 bounds=[465,185][1425,1103] userId=0 visible=true\n"
            +"  taskId=13299: x.y/x.y.Z bounds=[0,0][1,1] userId=0\n";
        List<String[]> r=WorkspaceHelper.rootTasks(new BufferedReader(new StringReader(sample)));
        assert r.size()==2 : r.size();
        assert Arrays.equals(r.get(0),new String[]{"13252","170","com.sec.android.gallery3d/com.samsung.android.gallery.app.activity.GalleryActivity"});
        assert Arrays.equals(r.get(1),new String[]{"13251","169","com.sec.android.app.myfiles/com.sec.android.app.myfiles.ui.activity.MainActivity1"});
        java.util.regex.Matcher m=WorkspaceHelper.OVERVIEW_TOGGLE.matcher("I/HoneySpace.OverviewEventHandler(30328): isOverviewResumed[174]=true");
        assert m.find() && m.group(1).equals("174");
        assert !WorkspaceHelper.OVERVIEW_TOGGLE.matcher("isOverviewResumed[174]=false").find();
        System.out.println("PASS: root task parsing, overview toggle line");
    }
}

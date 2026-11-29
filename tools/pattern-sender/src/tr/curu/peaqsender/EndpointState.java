package tr.curu.peaqsender;
import java.io.IOException;
/** Standard USB endpoint status / CLEAR_FEATURE(ENDPOINT_HALT), no device reset. */
public final class EndpointState {
    public static boolean ready(VideoSetup.Control control,int endpoint)throws IOException {
        byte[] status=new byte[2];
        if(control.transfer(0x82,0,0,endpoint,status,2,100)!=2)throw new IOException("Endpoint status unavailable");
        boolean halted=(status[0]&1)!=0;
        if(halted && control.transfer(0x02,1,0,endpoint,null,0,100)!=0)throw new IOException("Endpoint halt could not be cleared");
        return halted;
    }
}

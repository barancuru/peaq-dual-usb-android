package tr.curu.peaqsender;
import java.io.IOException;
public final class EndpointStateTest {
    static void require(boolean value){if(!value)throw new AssertionError();}
    public static void main(String[] args)throws Exception {
        for(boolean halted:new boolean[]{false,true}) {
            int[] calls={0};
            boolean cleared=EndpointState.ready((t,r,v,i,d,n,ms)->{
                int step=calls[0]++;require(v==0 && i==1 && ms==100);
                if(step==0){require(t==0x82 && r==0 && n==2);d[0]=(byte)(halted?1:0);return 2;}
                require(halted && step==1 && t==2 && r==1 && n==0 && d==null);return 0;
            },1);
            require(cleared==halted && calls[0]==(halted?2:1));
        }
        try {EndpointState.ready((t,r,v,i,d,n,ms)->-1,1);throw new AssertionError();}catch(IOException expected){}
        System.out.println("PASS: standard endpoint status, conditional halt clear and fail-stop");
    }
}

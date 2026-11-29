package tr.curu.peaqsender;

import java.io.IOException;
import java.util.Arrays;

public final class VideoSetupTest {
    static byte[] tables() {
        byte[] value = new byte[138];
        for (int o : new int[]{0,69}) {
            value[o]=(byte)255; value[o+1]=(byte)219; value[o+3]=67; value[o+4]=(byte)(o/69);
            Arrays.fill(value,o+5,o+69,(byte)1);
        }
        return value;
    }
    static void require(boolean condition) { if (!condition) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        for (int shortStatus : new int[]{1,2}) {
            int[] calls = {0};
            VideoSetup.initialize((type,request,value,index,data,length,timeout)-> {
                int step=calls[0]++;
                require(index==0 && timeout==100);
                if (step<3) {
                    require(type==0x41 && request==0x83 && value==step+1 && length==138);
                    require(Arrays.equals(data,tables()));
                } else if (step==4) {
                    require(type==0x41 && request==0x81 && value==0 && length==4);
                    require(Arrays.equals(data,new byte[]{(byte)128,7,56,4}));
                } else {
                    require(type==0xc1 && request==0x40 && value==0 && length==2);
                    return shortStatus;
                }
                return length;
            }, tables(), ()->false);
            require(calls[0]==6);
        }
        for (int failStep=0;failStep<6;failStep++) {
            final int failure=failStep;
            int[] calls={0};
            try {
                VideoSetup.initialize((t,r,v,i,d,n,ms)->calls[0]++==failure ? -1 : n,tables(),()->false);
                throw new AssertionError("failure accepted");
            } catch (IOException expected) { require(calls[0]==failure+1); }
        }
        try {
            VideoSetup.initialize((t,r,v,i,d,n,ms)->{throw new AssertionError();},tables(),()->true);
            throw new AssertionError();
        } catch (IOException expected) {}
        byte[] malformed=tables(); malformed[4]=2;
        try {
            VideoSetup.initialize((t,r,v,i,d,n,ms)->{throw new AssertionError();},malformed,()->false);
            throw new AssertionError();
        } catch (IOException expected) {}
        int[] tableCalls={0};
        VideoSetup.applyTables((t,r,v,i,d,n,ms)-> {
            int step=tableCalls[0]++;
            require(i==0 && ms==100);
            if(step<3) require(t==0x41 && r==0x83 && v==step+1 && n==138);
            else require(step==3 && t==0xc1 && r==0x40 && v==0 && n==2);
            return step==3?1:n;
        },JpegProfiles.fineTables(),()->false);
        require(tableCalls[0]==4);
        int[] restartCalls={0};
        VideoSetup.restartVideo((t,r,v,i,d,n,ms)->{
            int step=restartCalls[0]++;
            if(step<2) {
                require(t==0x41 && r==0x81 && v==0 && i==0 && n==4 && ms==500);
                require(Arrays.equals(d,step==0?new byte[4]:new byte[]{(byte)128,7,56,4}));
            }
            return t==0xc1?1:n;
        },JpegProfiles.fineTables(),()->false);
        require(restartCalls[0]==8);
        System.out.println("PASS: setup tuples/order, short status, fail-stop, cancellation and table validation");
    }
}

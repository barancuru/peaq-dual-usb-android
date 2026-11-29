package tr.curu.peaqsender;
import java.util.*;
/** 0.48: islow tamsayı DCT + nicemleme, eski double DCT'den en çok 1 farklı; farklı katsayı oranı raporlanır. */
public final class DctTest {
    public static void main(String[] args) throws Exception {
        Random random=new Random(5); int[] in=new int[64],a=new int[64],b=new int[64]; long total=0,diff=0; int max=0;
        int[][] qs={new int[64],new int[64]}; Arrays.fill(qs[0],4); for(int i=0;i<64;i++)qs[1][i]=2+i/4;
        for(int n=0;n<200000;n++) {
            int kind=n%3;
            for(int i=0;i<64;i++) in[i]=kind==0?random.nextInt(256)-128:kind==1?((i%8)*20+(i/8)*9-128+random.nextInt(9)):(random.nextInt(2)==0?-100:90);
            int[] q=qs[n%2];
            TileEncoder.referenceQuantized(in,q,a);
            TileEncoder.fdctIslow(in,b);
            for(int i=0;i<64;i++){int d=q[i]<<3,c=b[i];b[i]=c<0?-((-c+(d>>1))/d):(c+(d>>1))/d;}
            for(int i=0;i<64;i++){total++;int e=Math.abs(a[i]-b[i]);if(e>0)diff++;max=Math.max(max,e);}
        }
        assert max<=1 : "en büyük fark "+max;
        System.out.printf(Locale.ROOT,"PASS: islow vs double DCT: max diff %d, %.3f%% coefficients differ (200k blocks)%n",max,100.0*diff/total);
    }
}

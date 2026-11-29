package tr.curu.peaqsender;

/** Explicit aspect-fit versus native-pixel center crop; no USB or Android dependencies. */
public final class FrameMapping {
    private static void check(int[] source,int sw,int sh,int dw,int dh) {
        if(sw<=0 || sh<=0 || dw<=0 || dh<=0 || (long)sw*sh!=source.length || (long)dw*dh>3840L*2160)
            throw new IllegalArgumentException("Invalid mapping geometry");
    }
    public static int[] crop(int[] source,int sw,int sh,int dw,int dh) {
        check(source,sw,sh,dw,dh);int[] target=new int[dw*dh];
        int width=Math.min(sw,dw),height=Math.min(sh,dh);
        int sx=(sw-width)/2,sy=(sh-height)/2,dx=(dw-width)/2,dy=(dh-height)/2;
        for(int y=0;y<height;y++)System.arraycopy(source,(sy+y)*sw+sx,target,(dy+y)*dw+dx,width);
        return target;
    }
    public static int[] fit(int[] source,int sw,int sh,int dw,int dh) {
        check(source,sw,sh,dw,dh);int[] target=new int[dw*dh];
        double ratio=Math.min((double)dw/sw,(double)dh/sh);
        int width=Math.max(1,Math.min(dw,(int)Math.round(sw*ratio)));
        int height=Math.max(1,Math.min(dh,(int)Math.round(sh*ratio)));
        int dx=(dw-width)/2,dy=(dh-height)/2;
        int[] x0=new int[width],x1=new int[width];double[] fx=new double[width];
        for(int x=0;x<width;x++) {
            double at=Math.max(0,Math.min(sw-1,(x+0.5)*sw/width-0.5));
            x0[x]=(int)at;x1[x]=Math.min(sw-1,x0[x]+1);fx[x]=at-x0[x];
        }
        for(int y=0;y<height;y++) {
            double at=Math.max(0,Math.min(sh-1,(y+0.5)*sh/height-0.5));
            int y0=(int)at,y1=Math.min(sh-1,y0+1);double fy=at-y0;
            for(int x=0;x<width;x++) {
                int a=source[y0*sw+x0[x]],b=source[y0*sw+x1[x]],c=source[y1*sw+x0[x]],d=source[y1*sw+x1[x]];
                int pixel=0;
                for(int shift=0;shift<=16;shift+=8) {
                    double top=((a>>>shift)&255)*(1-fx[x])+((b>>>shift)&255)*fx[x];
                    double bottom=((c>>>shift)&255)*(1-fx[x])+((d>>>shift)&255)*fx[x];
                    pixel|=((int)Math.round(top*(1-fy)+bottom*fy))<<shift;
                }
                target[(dy+y)*dw+dx+x]=pixel;
            }
        }
        return target;
    }
}

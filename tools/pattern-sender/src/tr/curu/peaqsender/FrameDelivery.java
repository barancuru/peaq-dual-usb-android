package tr.curu.peaqsender;

/** Source identity is counted only when a complete ordered buffer reaches USB. */
public final class FrameDelivery {
    private long selected,last=-1;
    public long frames,unique;
    public void select(long sequence) {selected=sequence;}
    public void complete() {frames++;if(selected!=last){unique++;last=selected;}}
}

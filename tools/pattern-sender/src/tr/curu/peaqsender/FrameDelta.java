package tr.curu.peaqsender;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

/** Experimental indexed-grid filter: the first sparse hardware trial corrupted output.
 * NOT enabled in live streaming. Offline reconstruction does not prove wire compatibility.
 * Any future caller must commit its baseline only AFTER a complete successful send.
 */
public final class FrameDelta {
    private static final int FINAL=0x08000000;
    public static final class Frame {
        public final byte[] data;
        final int[] offsets,lengths,order;
        Frame(byte[] value,int count){data=value;offsets=new int[count];lengths=new int[count];order=new int[count];}
    }
    public static final class Update {
        public final byte[] data;
        public final int changed;
        Update(byte[] value,int count){data=value;changed=count;}
    }
    private static int word(byte[] data,int offset) {
        return (data[offset]&255)|((data[offset+1]&255)<<8)|((data[offset+2]&255)<<16)|(data[offset+3]<<24);
    }
    private static void put(ByteArrayOutputStream output,int value){for(int i=0;i<4;i++)output.write(value>>>(i*8));}
    public static Frame parse(byte[] data,int count)throws IOException {
        if(count<1 || count>65536 || data.length<129 || (data.length-1)%128!=0)throw new IOException("Invalid full-frame shape");
        Frame frame=new Frame(data,count);boolean[] seen=new boolean[count];int offset=0,n=0;
        while(true) {
            if(offset+4>data.length-1 || n>=count)throw new IOException("Truncated or oversized full grid");
            int header=word(data,offset),index=(header>>>10)&65535,size=(header&0x3fc)+4;
            if((header>>>28)!=13 || (header&3)!=1 || (header&0x04000000)!=0 || size>768 || index>=count || seen[index])
                throw new IOException("Unsupported or repeated tile");
            if(offset+4+size>data.length-1)throw new IOException("Truncated tile");
            seen[index]=true;frame.order[n++]=index;frame.offsets[index]=offset;frame.lengths[index]=size+4;offset+=size+4;
            if((header&FINAL)!=0)break;
        }
        if(n!=count || offset>=data.length-1)throw new IOException("Incomplete full grid or missing padding");
        while(offset<data.length-1) {
            if(offset+4>data.length-1 || word(data,offset)!=0xffffd9ff)throw new IOException("Invalid frame padding");
            offset+=4;
        }
        return frame;
    }
    public static Update between(Frame previous,Frame current)throws IOException {
        if(previous==null)return new Update(current.data,current.order.length);
        if(previous.order.length!=current.order.length)throw new IOException("Grid changed");
        ByteArrayOutputStream out=new ByteArrayOutputStream();int last=-1,changed=0;
        for(int index:current.order) {
            int at=current.offsets[index],old=previous.offsets[index],length=current.lengths[index];
            boolean equal=length==previous.lengths[index]
                && (word(current.data,at)&~FINAL)==(word(previous.data,old)&~FINAL);
            if(equal)for(int i=4;i<length;i++)if(current.data[at+i]!=previous.data[old+i]){equal=false;break;}
            if(equal)continue;
            last=out.size();put(out,word(current.data,at)&~FINAL);out.write(current.data,at+4,length-4);changed++;
        }
        if(changed==0)return null;
        byte[] body=out.toByteArray();int header=word(body,last)|FINAL;
        for(int i=0;i<4;i++)body[last+i]=(byte)(header>>>(i*8));
        out.reset();out.write(body,0,body.length);
        int padding=128-out.size()%128;
        for(int i=0;i<padding;i+=4)put(out,0xffffd9ff);
        out.write(current.data[current.data.length-1]); // Preserve the caller's experimental opaque byte.
        return new Update(out.toByteArray(),changed);
    }
}

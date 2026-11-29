package tr.curu.peaqsender;

import java.io.*;
import java.util.*;
import java.util.function.BooleanSupplier;

/** Original baseline 4:4:4 JPEG tile encoder using caller-supplied table definitions. */
public final class TileEncoder {
    private static final int[] ZIG = {0,1,8,16,9,2,3,10,17,24,32,25,18,11,4,5,
        12,19,26,33,40,48,41,34,27,20,13,6,7,14,21,28,35,42,49,56,57,50,43,36,
        29,22,15,23,30,37,44,51,58,59,52,45,38,31,39,46,53,60,61,54,47,55,62,63};
    private static final double[][] BASIS = new double[8][8];
    static {
        for(int u=0;u<8;u++) for(int x=0;x<8;x++)
            BASIS[u][x]=0.5*(u==0?1/Math.sqrt(2):1)*Math.cos((2*x+1)*u*Math.PI/16);
    }
    private final int[][] quant = new int[4][64]; // 0,1 fine (slot 1); 2,3 coarse (slot 2), 0.65
    private final int[][] codes = new int[4][256], lengths = new int[4][256];
    /** Per-thread scratch state; tables above are read-only after construction, so workers share them. */
    private final class Worker {
        final LinkedHashMap<Key,byte[]> cache = new LinkedHashMap<Key,byte[]>(256,0.75f,true) {
            @Override protected boolean removeEldestEntry(Map.Entry<Key,byte[]> entry) { return size()>256; }
        };
        final int[] tile = new int[256];
        final Key lookup = new Key(tile,false);
        final double[] values = new double[64], temp = new double[64];
        final int[] samples = new int[64];
        final int[] coeff = new int[64];
        int qset; // 0 = fine tables, 2 = coarse tables (0.65 per-tile quality)
        int misses, reused; long limited;
    }
    private final Worker[] workers;
    private final java.util.concurrent.ExecutorService pool;
    private int misses;
    public int cacheMisses() { return misses; }
    // Position cache (0.45): previous frame's pixels and final scan per tile position. A tile whose 32x8 pixels are
    // unchanged reuses its bytes, so a cursor move re-encodes a few tiles instead of all 8100. Tiles are coded
    // independently (DC predictor reset per tile), so the frame bytes are identical to a full encode.
    private int[] previous; private byte[][] previousScan; private int previousWidth, previousHeight;
    // 0.49: protocol order is column-major, so each column's bytes (headers + scans + padding) are cached and rebuilt
    // by the worker that owns the column only when one of its tiles changed; assembly is then one copy per column.
    private byte[][] columnBytes;
    // Sparse mode (0.50, experimental, off unless the stream enables it). Vendor libjxenc (BlockEncoder::ToggleScreen,
    // CheckFrameBufferBlock, Compress) keeps two host "screens" and resends a tile until both are current, which
    // implies the panel alternates two frame buffers per frame. A sparse frame for buffer p therefore carries every
    // tile whose content generation differs from what buffer p last received, plus a few round-robin refresh tiles.
    private int[] tileGeneration; private int[][] bufferGeneration; private int frameNumber, refreshCursor;
    private boolean buildColumns=true;
    /** 0.54: optional tile backend (GPU). It replaces phase 1 only: change detection and per-tile encoding. */
    public interface Backend {
        int SAME=-2, OVERFLOW=-1;
        /** sizes[t] = scan length, SAME (unchanged since the last call) or OVERFLOW (CPU must encode); scans[t] set when length.
         *  coarse[t] bit 0: coarse tables (0.65); bit 1: encode even if unchanged (fine re-encode of a calm tile, 0.71). */
        void encode(int[] rgb,boolean force,int[] coarse,int[] sizes,byte[][] scans) throws IOException;
        /** 0.73 pipelined use: submit returns without waiting; collect returns the oldest submitted frame's results. */
        default boolean pipelined(){return false;}
        default void submit(int[] rgb,boolean force,int[] coarse) throws IOException {throw new IOException("not pipelined");}
        default void collect(int[] sizes,byte[][] scans) throws IOException {throw new IOException("not pipelined");}
        /**
         * 0.77: true when the backend decides bit 0 itself for tiles marked hot (bit 2) and writes the chosen controls
         * back (encode: into the coarse array; collect: into ctl). The CPU then skips its own sharpness scan.
         */
        default boolean picksTables(){return false;}
        default void collect(int[] sizes,byte[][] scans,int[] ctl) throws IOException {collect(sizes,scans);}
        /**
         * 0.78: true when the backend keeps the pixels of the last collected frame, so the encoder needs no CPU copy:
         * readTile returns one tile of that frame (32x8, row-major) and reencode re-runs the encoder on it with new
         * controls (calm upgrades on keep-alive frames). Requires an empty pipeline for reencode.
         */
        default boolean pixelsOnBackend(){return false;}
        default void readTile(int tile,int[] into) throws IOException {throw new IOException("no backend pixels");}
        default void reencode(int[] ctl,int[] sizes,byte[][] scans) throws IOException {throw new IOException("no backend pixels");}
    }
    public Backend backend;
    private boolean backendForce=true; private int[] backendSizes; private byte[][] backendScans; private int[] backendCoarse;
    /** Tables for a backend: quant[4][64] natural order (fine luma, chroma, coarse luma, chroma), then Huffman code<<8|length. */
    public int[] backendTables() {
        int[] out=new int[256+1024];
        for(int set=0;set<4;set++) for(int i=0;i<64;i++) out[set*64+i]=quant[set][i];
        for(int table=0;table<4;table++) for(int s=0;s<256;s++) out[256+table*256+s]=codes[table][s]<<8|lengths[table][s];
        return out;
    }
    /** Tiles taken from the position cache in the last encode (for reporting/tests). */
    public int reusedTiles;
    public TileEncoder(byte[] dqt, byte[] dht) throws IOException { this(dqt,dht,1); }
    /** @param threads tile workers (0.46: changed tiles of one frame are encoded in parallel; output is unchanged). */
    public TileEncoder(byte[] dqt, byte[] dht, int threads) throws IOException {
        int n=Math.max(1,Math.min(8,threads));
        workers=new Worker[n]; for(int i=0;i<n;i++) workers[i]=new Worker();
        pool=n==1?null:java.util.concurrent.Executors.newFixedThreadPool(n-1,r->{Thread th=new Thread(r,"peaq-tile");th.setDaemon(true);return th;});
        parseDqt(dqt,quant,0);
        boolean[] seen=new boolean[4];
        for(int o=0;o<dht.length;) {
            if(o+4>dht.length || u(dht[o])!=255 || u(dht[o+1])!=196) throw new IOException("DHT marker");
            int end=o+2+(u(dht[o+2])<<8|u(dht[o+3])); o+=4;
            if(end>dht.length || end<=o) throw new IOException("DHT length");
            while(o<end) {
                if(o+17>end) throw new IOException("DHT counts");
                int selector=u(dht[o++]);
                int table=selector==0?0:selector==1?1:selector==16?2:selector==17?3:-1;
                if(table<0 || seen[table]) throw new IOException("DHT selector");
                seen[table]=true;
                int[] counts=new int[16]; int total=0;
                for(int i=0;i<16;i++) total+=(counts[i]=u(dht[o++]));
                if(o+total>end) throw new IOException("DHT symbols");
                int code=0;
                for(int size=1;size<=16;size++) {
                    if(code+counts[size-1]>(1<<size)) throw new IOException("Oversubscribed DHT");
                    for(int j=0;j<counts[size-1];j++) {
                        int symbol=u(dht[o++]);
                        if(lengths[table][symbol]!=0) throw new IOException("Duplicate DHT symbol");
                        codes[table][symbol]=code++; lengths[table][symbol]=size;
                    }
                    code<<=1;
                }
            }
        }
        for(boolean value:seen) if(!value) throw new IOException("Missing DHT");
        quant[2]=quant[0].clone(); quant[3]=quant[1].clone();
    }
    /** Stops the worker threads (0.67: each session used to leave its pool threads behind). */
    public void close(){ if(pool!=null) pool.shutdownNow(); }
    public byte[] encode(int[] rgb, int width, int height, BooleanSupplier cancelled) throws IOException {
        if(width<=0 || height<=0 || width%32!=0 || height%8!=0 || (long)width*height!=rgb.length
                || (long)(width/32)*(height/8)>65536) throw new IOException("Invalid aligned geometry");
        final int columns=width/32, rows=height/8;
        if(previous==null || previousWidth!=width || previousHeight!=height) {
            previous=new int[width*height]; previousScan=new byte[columns*rows][]; previousWidth=width; previousHeight=height;
            columnBytes=new byte[columns][];
        }
        adaptState(columns*rows); adaptFrame++;
        if(backend!=null) {backendUpdate(rgb,width,columns,rows);return assembleColumns();} // upgrades ran on the GPU
        // Phase 1: bring every tile's scan up to date. Workers take interleaved columns, so each tile (pixels in
        // `previous`, bytes in `previousScan`) is written by exactly one thread.
        final int n=workers.length;
        java.util.List<java.util.concurrent.Future<?>> pending=new java.util.ArrayList<>();
        for(int k=1;k<n;k++) {
            final int part=k;
            pending.add(pool.submit(()->{updateTiles(workers[part],part,n,rgb,width,columns,rows,cancelled);return null;}));
        }
        IOException failure=null;
        try {updateTiles(workers[0],0,n,rgb,width,columns,rows,cancelled);}catch(IOException error){failure=error;}
        for(java.util.concurrent.Future<?> f:pending) {
            try {f.get();}
            catch(InterruptedException error){Thread.currentThread().interrupt();if(failure==null)failure=new IOException("Encoding interrupted",error);}
            catch(java.util.concurrent.ExecutionException error){
                if(failure==null)failure=error.getCause() instanceof IOException?(IOException)error.getCause():new IOException("Tile worker failed",error.getCause());
            }
        }
        reusedTiles=0;misses=0;
        for(Worker w:workers){reusedTiles+=w.reused;misses+=w.misses;}
        long limited=0;for(Worker w:workers)limited+=w.limited;limitedTiles=limited;
        if(failure!=null) throw failure;
        upgradeCalmTiles(width,columns,rows);
        return assembleColumns();
    }
    /** Phase 2: concatenate the cached columns in protocol order, then the 128-byte padding and transport byte. */
    private byte[] assembleColumns() throws IOException {
        long total=0; for(byte[] column:columnBytes) total+=column.length;
        if(total>8*1024*1024-129) throw new IOException("Frame exceeds USB budget");
        int padding=128-(int)(total%128);
        byte[] frame=new byte[(int)total+padding+1];
        int at=0; for(byte[] column:columnBytes){System.arraycopy(column,0,frame,at,column.length);at+=column.length;}
        for(int i=0;i<padding;i+=4){frame[at++]=(byte)0xff;frame[at++]=(byte)0xd9;frame[at++]=(byte)0xff;frame[at++]=(byte)0xff;}
        frame[at]=0; // Explicit experimental transport byte; meaning remains unresolved.
        return frame;
    }
    /**
     * Experimental sparse frame for panel buffer {@code parity}: tiles whose content that buffer has not received
     * (both buffers start empty, so the first two frames are complete) plus {@code refresh} round-robin tiles.
     * Same record format as {@link #encode}: header per tile, last record flagged, 128-byte padding, one extra byte.
     */
    public byte[] encodeSparse(int[] rgb,int width,int height,int parity,int refresh,BooleanSupplier cancelled) throws IOException {
        return encodeSparse(rgb,width,height,parity,refresh,cancelled,false);
    }
    /**
     * 0.79 zero copy: the backend takes the frame from its own source (the panel's SurfaceTexture), so no pixels pass
     * through the CPU. Needs a backend with pixelsOnBackend() and picksTables().
     */
    public byte[] encodeSparseFromBackend(int width,int height,int parity,int refresh,BooleanSupplier cancelled) throws IOException {
        if(backend==null || !backend.pixelsOnBackend() || !backend.picksTables()) throw new IOException("Backend cannot supply pixels");
        sourceOnBackend=true;
        try {return encodeSparse(null,width,height,parity,refresh,cancelled,false);} finally {sourceOnBackend=false;}
    }
    private boolean sourceOnBackend;
    /** {@code unchanged}: the caller knows the pixels equal the previous call's (0.60), so change detection is skipped. */
    public byte[] encodeSparse(int[] rgb,int width,int height,int parity,int refresh,BooleanSupplier cancelled,boolean unchanged) throws IOException {
        if(width<=0 || height<=0 || width%32!=0 || height%8!=0 || (rgb!=null && (long)width*height!=rgb.length)
                || (long)(width/32)*(height/8)>65536 || (parity&~1)!=0) throw new IOException("Invalid aligned geometry");
        final int columns=width/32, rows=height/8, tiles=columns*rows;
        if(previous==null || previousWidth!=width || previousHeight!=height) {
            previous=new int[width*height]; previousScan=new byte[tiles][]; previousWidth=width; previousHeight=height;
            columnBytes=new byte[columns][]; tileGeneration=null;
        }
        if(tileGeneration==null) {
            tileGeneration=new int[tiles]; bufferGeneration=new int[2][tiles];
            Arrays.fill(bufferGeneration[0],-1); Arrays.fill(bufferGeneration[1],-1);
            Arrays.fill(previousScan,null); // re-encode everything once so every tile has a generation
            backendForce=true;
        }
        boolean skip=unchanged && !backendForce && previousScan[0]!=null; // a fresh state must still encode once
        adaptState(tiles); adaptFrame++;
        if(rgb==null && !skip && !sourceOnBackend) throw new IOException("Pixels required: no previous frame to reuse");
        frameNumber++;
        boolean piped=backend!=null && pipeline && backend.pipelined();
        if(skip) { if(piped && pipePending) backendPipelined(null,width,columns,rows); else reusedTiles=tiles; }
        else if(piped) backendPipelined(rgb,width,columns,rows);
        else if(backend!=null) backendUpdate(rgb,width,columns,rows);
        else try {
            final int n=workers.length;
            java.util.List<java.util.concurrent.Future<?>> pending=new java.util.ArrayList<>();
            for(int k=1;k<n;k++){final int part=k;pending.add(pool.submit(()->{updateTiles(workers[part],part,n,rgb,width,columns,rows,cancelled);return null;}));}
            IOException failure=null;
            try {updateTiles(workers[0],0,n,rgb,width,columns,rows,cancelled);}catch(IOException error){failure=error;}
            for(java.util.concurrent.Future<?> f:pending) {
                try {f.get();}
                catch(InterruptedException error){Thread.currentThread().interrupt();if(failure==null)failure=new IOException("Encoding interrupted",error);}
                catch(java.util.concurrent.ExecutionException error){
                    if(failure==null)failure=error.getCause() instanceof IOException?(IOException)error.getCause():new IOException("Tile worker failed",error.getCause());
                }
            }
            reusedTiles=0;for(Worker w:workers)reusedTiles+=w.reused;
            if(failure!=null) throw failure;
        } finally {}
        backendForce=false; // phase 1 completed once: later unchanged frames may skip it
        if(skip && backend!=null && backend.pixelsOnBackend()) upgradeCalmOnBackend(width,columns,rows);
        else if(backend==null || skip) upgradeCalmTiles(width,columns,rows); // with a backend, phase 1 already upgraded
        int[] target=bufferGeneration[parity];
        // Hybrid (0.53): when the target buffer misses more than half the tiles, a complete frame from the column
        // cache is cheaper to assemble and rewrites the whole buffer, so the bookkeeping stays exact.
        int missing=0; for(int slot=0;slot<tiles;slot++) if(target[slot]!=tileGeneration[slot]) missing++;
        if(missing*2>tiles) {
            byte[] full=assembleColumns();
            System.arraycopy(tileGeneration,0,target,0,tiles);
            lastSparseTiles=tiles; lastSparseFull=true;
            return full;
        }
        lastSparseFull=false;
        boolean[] send=new boolean[tiles]; int count=0; long size=0;
        int start=refreshCursor; refreshCursor=(refreshCursor+Math.max(0,refresh))%tiles;
        for(int i=0;i<Math.max(0,refresh) && i<tiles;i++) send[(start+i)%tiles]=true;
        for(int slot=0;slot<tiles;slot++) if(target[slot]!=tileGeneration[slot]) send[slot]=true;
        for(int slot=0;slot<tiles;slot++) if(send[slot]) {
            count++; int s=Math.max(4,(previousScan[slot].length+3)&~3);
            if(s>768) throw new IOException("Unvalidated raw tile fallback required");
            size+=4+s;
        }
        if(count==0) { send[start%tiles]=true; count=1; size+=4+Math.max(4,(previousScan[start%tiles].length+3)&~3); }
        if(size>8*1024*1024-129) throw new IOException("Frame exceeds USB budget");
        int padding=128-(int)(size%128);
        byte[] frame=new byte[(int)size+padding+1]; int at=0,lastHeader=-1;
        for(int x=0;x<columns;x++) for(int y=0;y<rows;y++) {
            int slot=y*columns+x; if(!send[slot]) continue;
            byte[] scan=previousScan[slot]; int s=Math.max(4,(scan.length+3)&~3);
            int header=0xd0000000|headerBits(slot)|(slot<<10)|(s-4);
            lastHeader=at;
            frame[at]=(byte)header;frame[at+1]=(byte)(header>>>8);frame[at+2]=(byte)(header>>>16);frame[at+3]=(byte)(header>>>24);
            System.arraycopy(scan,0,frame,at+4,scan.length); at+=4+s;
            target[slot]=tileGeneration[slot];
        }
        frame[lastHeader+3]|=0x08; // terminal flag on the last emitted record (vendor Compress: |= 0x8000000)
        for(int i=0;i<padding;i+=4){frame[at++]=(byte)0xff;frame[at++]=(byte)0xd9;frame[at++]=(byte)0xff;frame[at++]=(byte)0xff;}
        frame[at]=0; // usbdev::Write sends length+1, so the aligned frame never ends on a full USB packet
        lastSparseTiles=count;
        return frame;
    }
    /** Records in the last sparse frame (reporting); lastSparseFull = it was sent as a complete frame. */
    public int lastSparseTiles; public boolean lastSparseFull;
    /** Builds one column's bytes: per tile a 32-bit header (index, size, last-tile flag), the scan, zero padding. */
    private byte[] buildColumn(byte[][] scans,int x,int columns,int rows) throws IOException {
        int size=0;
        for(int y=0;y<rows;y++) {
            int s=Math.max(4,(scans[y*columns+x].length+3)&~3);
            if(s>768) throw new IOException("Unvalidated raw tile fallback required");
            size+=4+s;
        }
        byte[] out=new byte[size]; int at=0;
        for(int y=0;y<rows;y++) {
            byte[] scan=scans[y*columns+x]; int s=Math.max(4,(scan.length+3)&~3);
            int header=0xd0000000|headerBits(y*columns+x)|((y*columns+x)<<10)|(s-4);
            if(x==columns-1 && y==rows-1) header|=0x08000000;
            out[at]=(byte)header;out[at+1]=(byte)(header>>>8);out[at+2]=(byte)(header>>>16);out[at+3]=(byte)(header>>>24);
            System.arraycopy(scan,0,out,at+4,scan.length); at+=4+s; // remaining bytes stay zero
        }
        return out;
    }
    static final int UPGRADE_PER_FRAME=1024; // spreads the fine re-encode when a whole video area calms down at once
    /** Re-encodes calm coarse tiles with the fine tables from the last pixels kept in `previous` (no new frame needed). */
    private void upgradeCalmTiles(int width,int columns,int rows) throws IOException {
        if(!adaptive) return;
        Worker w=workers[0]; boolean[] dirty=null; int done=0;
        for(int slot=0;slot<columns*rows && done<UPGRADE_PER_FRAME;slot++) {
            if(!calm(slot) || previousScan[slot]==null) continue;
            int x=slot%columns,y=slot/columns;
            for(int row=0;row<8;row++) System.arraycopy(previous,(y*8+row)*width+x*32,w.tile,row*32,32);
            w.qset=0;
            byte[] scan=encodeTile(w,64);
            if(budgeted) for(int keep:KEEP_STEPS) {if(((scan.length+3)&~3)<=768)break;scan=encodeTile(w,keep);w.limited++;}
            previousScan[slot]=scan; tileQuality[slot]=1; upgradedTiles++; done++;
            if(tileGeneration!=null) tileGeneration[slot]=frameNumber;
            if(dirty==null) dirty=new boolean[columns];
            dirty[x]=true;
        }
        if(dirty!=null) for(int x=0;x<columns;x++) if(dirty[x]) {columnBytes[x]=null;columnBytes[x]=buildColumn(previousScan,x,columns,rows);}
    }
    /** Phase 1 through the backend; OVERFLOW tiles go through the CPU budget path. Columns rebuilt on this thread. */
    /** Per-tile control for the backend: bit 0 coarse tables, bit 1 fine re-encode of a calm tile (0.71). */
    private void controls(int[] rgb,int width,int columns,int tiles,int[] into) {
        int upgrades=0;
        for(int slot=0;slot<tiles;slot++) {
            // 0.71: calm coarse tiles are re-encoded fine on the GPU (bit 1) instead of one by one on the CPU
            if(upgrades<UPGRADE_PER_FRAME && calm(slot) && previousScan[slot]!=null){into[slot]=2;upgrades++;}
            else if(gpuSharp) into[slot]=hot(slot)?4:0; // 0.77: the GPU measures sharpness and picks the tables
            else into[slot]=coarseFor(rgb,width,slot,columns)?1:0;
        }
    }
    private boolean gpuSharp;
    private void backendArrays(int tiles){
        gpuSharp=backend!=null && backend.picksTables();
        if(backendSizes==null || backendSizes.length!=tiles){backendSizes=new int[tiles];backendScans=new byte[tiles][];backendForce=true;}
        if(backendCoarse==null || backendCoarse.length!=tiles) backendCoarse=new int[tiles];
    }
    private void backendUpdate(int[] rgb,int width,int columns,int rows) throws IOException {
        int tiles=columns*rows;
        backendArrays(tiles);
        boolean force=backendForce;
        controls(rgb,width,columns,tiles,backendCoarse);
        backend.encode(rgb,force,backendCoarse,backendSizes,backendScans);
        backendForce=false;
        applyBackend(rgb,backendCoarse,width,columns,rows);
        if(rgb!=null) System.arraycopy(rgb,0,previous,0,rgb.length);
    }
    /**
     * Applies backendSizes/backendScans of the frame whose pixels and controls are given. 0.76: the caller makes
     * `previous` equal to that frame afterwards (one bulk copy or a buffer swap): a SAME tile already holds these
     * pixels, so per-tile row copies (64,800 arraycopy calls per full frame, ~30 % of app CPU in the profile) are gone.
     */
    private void applyBackend(int[] rgb,int[] ctl,int width,int columns,int rows) throws IOException {
        int tiles=columns*rows;
        Worker w=workers[0]; w.reused=0; boolean[] dirty=new boolean[columns];
        for(int slot=0;slot<tiles;slot++) {
            int size=backendSizes[slot], x=slot%columns, y=slot/columns;
            if(size==Backend.SAME && previousScan[slot]!=null) {w.reused++;continue;}
            byte[] scan; boolean first=previousScan[slot]==null;
            if(size>=0) scan=backendScans[slot];
            else {
                if(rgb!=null) for(int row=0;row<8;row++) System.arraycopy(rgb,(y*8+row)*width+x*32,w.tile,row*32,32);
                else backend.readTile(slot,w.tile); // 0.78: pixels stay on the GPU; only CPU-encoded tiles come back
                // a SAME tile is only encoded here when no scan exists yet; the GPU did not decide its tables then
                if(size==Backend.SAME && (ctl[slot]&4)!=0) ctl[slot]=(ctl[slot]&~1)|(sharpTile(w.tile)?0:1);
                w.qset=(ctl[slot]&1)!=0?2:0;
                scan=encodeTile(w,64);
                if(budgeted) for(int keep:KEEP_STEPS) {if(((scan.length+3)&~3)<=768)break;scan=encodeTile(w,keep);w.limited++;}
            }
            previousScan[slot]=scan; dirty[x]=true;
            if(tileGeneration!=null) tileGeneration[slot]=frameNumber;
            if(adaptive){
                tileQuality[slot]=(byte)((ctl[slot]&1)!=0?2:1);
                if((ctl[slot]&2)!=0) upgradedTiles++;
                else if(!first) lastChange[slot]=adaptFrame;
            }
        }
        for(int x=0;x<columns;x++) if(dirty[x] || columnBytes[x]==null) {columnBytes[x]=null;columnBytes[x]=buildColumn(previousScan,x,columns,rows);}
        reusedTiles=w.reused; long limited=0;for(Worker k:workers)limited+=k.limited;limitedTiles=limited;
    }
    /**
     * 0.73 pipeline (sparse mode, pipelined backend): frame N is submitted before frame N-1's results are collected,
     * so the GPU queue wait overlaps; packets run one frame behind. A call without pixels (keep-alive) flushes the
     * pending frame, so the last change reaches the panel within one keep-alive. The first frame is synchronous.
     * Controls for N are computed before N-1 is applied (quality rule one frame staler: harmless).
     */
    public boolean pipeline;
    private boolean pipePending; private int[] pipePixels; private int[] pipeCtl, nextCtl;
    private void backendPipelined(int[] rgb,int width,int columns,int rows) throws IOException {
        int tiles=columns*rows;
        backendArrays(tiles);
        if(pipeCtl==null || pipeCtl.length!=tiles){pipeCtl=new int[tiles];nextCtl=new int[tiles];pipePixels=backend.pixelsOnBackend()?null:new int[width*rows*8];}
        if(rgb==null && !sourceOnBackend) { if(pipePending){backend.collect(backendSizes,backendScans,pipeCtl);applyPiped(width,columns,rows);pipePending=false;} return; }
        boolean first=backendForce;
        controls(rgb,width,columns,tiles,nextCtl);
        backend.submit(rgb,first,nextCtl);
        backendForce=false;
        if(pipePending){backend.collect(backendSizes,backendScans,pipeCtl);applyPiped(width,columns,rows);}
        if(!backend.pixelsOnBackend()) System.arraycopy(rgb,0,pipePixels,0,rgb.length); // the ring buffer may be refilled before this frame is applied
        int[] swap=pipeCtl; pipeCtl=nextCtl; nextCtl=swap; pipePending=true;
        if(first){backend.collect(backendSizes,backendScans,pipeCtl);applyPiped(width,columns,rows);pipePending=false;}
    }
    /** Applies the pending frame and swaps its pixel buffer in as `previous` (no copy). */
    private void applyPiped(int width,int columns,int rows) throws IOException {
        if(backend.pixelsOnBackend()){applyBackend(null,pipeCtl,width,columns,rows);return;} // 0.78: `previous` unused
        applyBackend(pipePixels,pipeCtl,width,columns,rows);
        int[] swap=previous; previous=pipePixels; pipePixels=swap;
    }
    /** 0.78: calm coarse tiles re-encoded fine on the backend from the last frame's pixels (keep-alive frames). */
    private void upgradeCalmOnBackend(int width,int columns,int rows) throws IOException {
        if(!adaptive) return;
        int tiles=columns*rows; backendArrays(tiles); int[] ctl=new int[tiles]; int n=0;
        for(int slot=0;slot<tiles && n<UPGRADE_PER_FRAME;slot++) if(calm(slot) && previousScan[slot]!=null){ctl[slot]=2;n++;}
        if(n==0) return;
        backend.reencode(ctl,backendSizes,backendScans);
        applyBackend(null,ctl,width,columns,rows);
    }
    private void updateTiles(Worker w,int part,int parts,int[] rgb,int width,int columns,int rows,BooleanSupplier cancelled)
            throws IOException {
        w.reused=0;w.misses=0;
        for(int x=part;x<columns;x+=parts) {
          boolean columnChanged=columnBytes[x]==null;
          for(int y=0;y<rows;y++) {
            if(cancelled.getAsBoolean()) {columnBytes[x]=null; throw new IOException("Encoding cancelled");}
            int slot=y*columns+x;
            if(previousScan[slot]!=null && sameTile(rgb,previous,width,x,y)) {w.reused++;continue;}
            columnChanged=true;
            boolean first=previousScan[slot]==null; // the initial complete encode is not a "change" for the quality rule
            w.qset=coarseFor(rgb,width,slot,columns)?2:0;
            for(int row=0;row<8;row++) System.arraycopy(rgb,(y*8+row)*width+x*32,w.tile,row*32,32);
            byte[] scan=null;
            if(contentCache && !adaptive){w.lookup.hash=Arrays.hashCode(w.tile);scan=w.cache.get(w.lookup);}
            if(scan==null) {
                scan=encodeTile(w,64); w.misses++;
                // Per-tile byte budget: a tile that would exceed the validated 768-byte limit is re-encoded keeping
                // fewer zig-zag AC coefficients (the decoder reads the dropped ones as zero). Tables stay unchanged.
                if(budgeted) for(int keep:KEEP_STEPS) {
                    if(((scan.length+3)&~3)<=768)break;
                    scan=encodeTile(w,keep);w.limited++;
                }
                if(contentCache && !adaptive)w.cache.put(new Key(w.tile,true),scan);
            }
            // Store pixels and bytes only after the tile is fully encoded, so a cancel never leaves a stale pair.
            for(int row=0;row<8;row++) System.arraycopy(rgb,(y*8+row)*width+x*32,previous,(y*8+row)*width+x*32,32);
            previousScan[slot]=scan;
            if(tileGeneration!=null) tileGeneration[slot]=frameNumber;
            if(adaptive){tileQuality[slot]=(byte)(w.qset==2?2:1);if(!first)lastChange[slot]=adaptFrame;}
          }
          if(columnChanged && !buildColumns) columnBytes[x]=null;
          else if(columnChanged) {columnBytes[x]=null; columnBytes[x]=buildColumn(previousScan,x,columns,rows);} // null first: a failed build never leaves stale bytes
        }
    }
    private static boolean sameTile(int[] a,int[] b,int width,int x,int y) {
        for(int row=0;row<8;row++) {
            int o=(y*8+row)*width+x*32;
            for(int i=0;i<32;i++) if(a[o+i]!=b[o+i]) return false;
        }
        return true;
    }
    private static final int[] KEEP_STEPS={48,36,28,21,15,10,6,3,1};
    /** When true, oversized tiles are re-encoded with fewer AC coefficients instead of failing the frame. */
    public boolean budgeted;
    /** Header low bits: panel quantisation table slot 1..3 (vendor enc_jpeg writes type&3 there). 0.64 probe. */
    public int headerTable=1;
    /**
     * 0.65 per-tile quality: with coarse tables set, a tile that changes again within HOT_FRAMES of its last change is
     * coded with the coarse tables (panel slot 2); a coarse tile unchanged for CALM_FRAMES is re-encoded fine (slot 1).
     * The 0.64 probe showed the panel decodes slot-2 tiles correctly. Off (null) = previous behaviour.
     */
    public void setCoarseTables(byte[] dqt) throws IOException { parseDqt(dqt,quant,2); adaptive=true; }
    /** Two DQT segments (luma, chroma; zig-zag order) into quant[into], quant[into+1] in natural order. */
    private static void parseDqt(byte[] dqt,int[][] quant,int into) throws IOException {
        if(dqt.length!=138) throw new IOException("Expected two DQT segments");
        for(int table=0;table<2;table++) {
            int o=table*69;
            if(u(dqt[o])!=255 || u(dqt[o+1])!=219 || u(dqt[o+2])!=0 || u(dqt[o+3])!=67 || u(dqt[o+4])!=table)
                throw new IOException("Unsupported DQT layout");
            for(int i=0;i<64;i++) {
                int v=u(dqt[o+5+i]); if(v==0) throw new IOException("Zero quantizer");
                quant[into+table][ZIG[i]]=v;
            }
        }
    }
    static final int HOT_FRAMES=2, CALM_FRAMES=15;
    private boolean adaptive; private int adaptFrame; private int[] lastChange; private byte[] tileQuality;
    /** Tiles re-encoded fine after calming down (reporting). */
    public long upgradedTiles;
    private void adaptState(int tiles){ if(lastChange==null || lastChange.length!=tiles){lastChange=new int[tiles];Arrays.fill(lastChange,-1000);tileQuality=new byte[tiles];Arrays.fill(tileQuality,(byte)1);} }
    private boolean hot(int slot){return adaptive && adaptFrame-lastChange[slot]<=HOT_FRAMES;}
    static final int SHARP_STEP=48, SHARP_EDGES=6; // 0.70: every other row, all adjacent pairs (half the 0.69 cost; 1-px strokes still seen)
    /**
     * 0.69: text-like tile (many sharp horizontal luma steps) keeps the fine tables even while it changes often,
     * so captions, buttons and scrolling text stay readable; only smooth moving content uses the coarse tables.
     */
    private boolean sharp(int[] rgb,int width,int x,int y) {
        int edges=0;
        for(int row=1;row<8;row+=2) {
            int o=(y*8+row)*width+x*32;
            int last=-1;
            for(int i=0;i<32;i++) {
                int p=rgb[o+i], luma=((p&255)+2*((p>>8)&255)+((p>>16)&255))>>2; // channel order does not matter for this sum
                if(last>=0 && Math.abs(luma-last)>=SHARP_STEP && ++edges>=SHARP_EDGES) return true;
                last=luma;
            }
        }
        return false;
    }
    /** {@link #sharp} on one 32x8 tile (row-major). */
    static boolean sharpTile(int[] tile) {
        int edges=0;
        for(int row=1;row<8;row+=2) {
            int last=-1;
            for(int i=0;i<32;i++) {
                int p=tile[row*32+i], luma=((p&255)+2*((p>>8)&255)+((p>>16)&255))>>2;
                if(last>=0 && Math.abs(luma-last)>=SHARP_STEP && ++edges>=SHARP_EDGES) return true;
                last=luma;
            }
        }
        return false;
    }
    private boolean coarseFor(int[] rgb,int width,int slot,int columns){return hot(slot) && !sharp(rgb,width,slot%columns,slot/columns);}
    private boolean calm(int slot){return adaptive && tileQuality[slot]==2 && adaptFrame-lastChange[slot]>=CALM_FRAMES;}
    private int headerBits(int slot){return adaptive?tileQuality[slot]:headerTable;}
    /** 0.47: input ints are 0xAABBGGRR (raw little-endian RGBA, FramePixels.abgrInto) instead of 0x00RRGGBB. */
    public boolean abgr;
    /** Content LRU (same pixels anywhere → same bytes). Off by default since 0.48: the position cache covers static
     *  content, and for video every lookup misses while costing a 256-int hash and copy per tile. */
    public boolean contentCache;
    /** Tiles re-encoded under the byte budget (cumulative, for reporting). */
    public long limitedTiles;
    /** Encodes the current tile keeping only the first {@code keep} zig-zag coefficients (64 = all). */
    private byte[] encodeTile(Worker w,int keep) throws IOException {
        final int[] tile=w.tile,coeff=w.coeff,samples=w.samples;
        Bits bits=new Bits(); int[] predictor=new int[3];
        for(int block=0;block<4;block++) for(int component=0;component<3;component++) {
            for(int y=0;y<8;y++) for(int x=0;x<8;x++) {
                int pixel=tile[y*32+block*8+x],r=abgr?pixel&255:(pixel>>16)&255,g=(pixel>>8)&255,b=abgr?(pixel>>16)&255:pixel&255;
                int value=component==0 ? ((19595*r+38470*g+7471*b+32768)>>16)-128
                    : component==1 ? (-11059*r-21709*g+32768*b+32768)>>16
                    : (32768*r-27439*g-5329*b+32768)>>16;
                samples[y*8+x]=value;
            }
            transform(w,component==0?0:1);
            int delta=coeff[0]-predictor[component]; predictor[component]=coeff[0];
            int category=category(delta),table=component==0?0:1;
            symbol(bits,table,category); amplitude(bits,delta,category);
            int run=0;
            for(int index=1;index<64;index++) {
                int value=index<keep?coeff[ZIG[index]]:0;
                if(value==0) { run++; continue; }
                while(run>=16) { symbol(bits,table+2,0xf0); run-=16; }
                category=category(value);
                if(category>10) throw new IOException("AC range exceeded");
                symbol(bits,table+2,(run<<4)|category); amplitude(bits,value,category); run=0;
            }
            if(run>0) symbol(bits,table+2,0);
        }
        return bits.finish();
    }
    private void transform(Worker w,int table) {
        final int[] samples=w.samples,coeff=w.coeff;
        boolean flat=true;
        for(int i=1;i<64;i++) if(samples[i]!=samples[0]) {flat=false;break;}
        if(flat) {
            Arrays.fill(coeff,0); coeff[0]=(int)Math.round(8.0*samples[0]/quant[table+w.qset][0]); return;
        }
        fdctIslow(samples,coeff);
        final int[] q=quant[table+w.qset];
        for(int i=0;i<64;i++) {
            int d=q[i]<<3,c=coeff[i]; // islow output is 8x the orthonormal DCT
            coeff[i]=c<0?-((-c+(d>>1))/d):(c+(d>>1))/d;
        }
    }
    // 0.48: libjpeg jfdctint ("islow") integer DCT, CONST_BITS 13, PASS1_BITS 2. Replaces the 1024-multiply double
    // matrix DCT; quantized coefficients differ from it by at most 1 (DctTest). Output = 8 x orthonormal DCT.
    private static final int CB=13,PB=2;
    private static int descale(int x,int n){return (x+(1<<(n-1)))>>n;} // int32 only: GLSL ES has no int64 (0.54)
    static void fdctIslow(int[] in,int[] out) {
        for(int r=0;r<64;r+=8) {
            int t0=in[r]+in[r+7],t7=in[r]-in[r+7],t1=in[r+1]+in[r+6],t6=in[r+1]-in[r+6];
            int t2=in[r+2]+in[r+5],t5=in[r+2]-in[r+5],t3=in[r+3]+in[r+4],t4=in[r+3]-in[r+4];
            int t10=t0+t3,t13=t0-t3,t11=t1+t2,t12=t1-t2;
            out[r]=(t10+t11)<<PB; out[r+4]=(t10-t11)<<PB;
            int z1=(t12+t13)*4433;
            out[r+2]=descale(z1+t13*6270,CB-PB); out[r+6]=descale(z1-t12*15137,CB-PB);
            int a1=t4+t7,a2=t5+t6,a3=t4+t6,a4=t5+t7,z5=(a3+a4)*9633;
            t4*=2446;t5*=16819;t6*=25172;t7*=12299;a1*=-7373;a2*=-20995;a3*=-16069;a4*=-3196;a3+=z5;a4+=z5;
            out[r+7]=descale(t4+a1+a3,CB-PB); out[r+5]=descale(t5+a2+a4,CB-PB);
            out[r+3]=descale(t6+a2+a3,CB-PB); out[r+1]=descale(t7+a1+a4,CB-PB);
        }
        for(int c=0;c<8;c++) {
            int t0=out[c]+out[c+56],t7=out[c]-out[c+56],t1=out[c+8]+out[c+48],t6=out[c+8]-out[c+48];
            int t2=out[c+16]+out[c+40],t5=out[c+16]-out[c+40],t3=out[c+24]+out[c+32],t4=out[c+24]-out[c+32];
            int t10=t0+t3,t13=t0-t3,t11=t1+t2,t12=t1-t2;
            out[c]=descale(t10+t11,PB); out[c+32]=descale(t10-t11,PB);
            int z1=(t12+t13)*4433;
            out[c+16]=descale(z1+t13*6270,CB+PB); out[c+48]=descale(z1-t12*15137,CB+PB);
            int a1=t4+t7,a2=t5+t6,a3=t4+t6,a4=t5+t7,z5=(a3+a4)*9633;
            t4*=2446;t5*=16819;t6*=25172;t7*=12299;a1*=-7373;a2*=-20995;a3*=-16069;a4*=-3196;a3+=z5;a4+=z5;
            out[c+56]=descale(t4+a1+a3,CB+PB); out[c+40]=descale(t5+a2+a4,CB+PB);
            out[c+24]=descale(t6+a2+a3,CB+PB); out[c+8]=descale(t7+a1+a4,CB+PB);
        }
    }
    /** Pre-0.48 reference: orthonormal double DCT + Math.round quantization (tests only). */
    static void referenceQuantized(int[] in,int[] q,int[] out) {
        double[] temp=new double[64];
        for(int y=0;y<8;y++) for(int u=0;u<8;u++){double s=0;for(int x=0;x<8;x++)s+=in[y*8+x]*BASIS[u][x];temp[y*8+u]=s;}
        for(int v=0;v<8;v++) for(int u=0;u<8;u++){double s=0;for(int y=0;y<8;y++)s+=temp[y*8+u]*BASIS[v][y];out[v*8+u]=(int)Math.round(s/q[v*8+u]);}
    }
    static int[] quantTable(TileEncoder e,int table){return e.quant[table];}
    private void symbol(Bits bits,int table,int symbol) throws IOException {
        if(symbol>255 || lengths[table][symbol]==0) throw new IOException("Missing Huffman symbol");
        bits.put(codes[table][symbol],lengths[table][symbol]);
    }
    private static int category(int value) { int n=Math.abs(value); return n==0?0:32-Integer.numberOfLeadingZeros(n); }
    private static void amplitude(Bits bits,int value,int count) { if(count>0) bits.put(value<0?value+(1<<count)-1:value,count); }
    private static int u(byte value) { return value&255; }
    private static void word(ByteArrayOutputStream out,int value) { for(int i=0;i<4;i++) out.write(value>>>(i*8)); }
    private static final class Key {
        final int[] pixels; int hash;
        Key(int[] value,boolean copy) { pixels=copy?value.clone():value; hash=Arrays.hashCode(value); }
        @Override public int hashCode() {return hash;}
        @Override public boolean equals(Object value) {return value instanceof Key && Arrays.equals(pixels,((Key)value).pixels);}
    }
    private static final class Bits {
        // 0.48: accumulates whole codes instead of one bit per loop step; identical bytes (incl. 0xFF00 stuffing).
        private byte[] out=new byte[1024]; private int size; private long accumulator; private int count;
        void put(int value,int length) {
            accumulator=(accumulator<<length)|(value&((1L<<length)-1)); count+=length;
            while(count>=8) {
                count-=8; int b=(int)(accumulator>>>count)&255;
                if(size+2>out.length) out=Arrays.copyOf(out,out.length*2);
                out[size++]=(byte)b; if(b==255) out[size++]=0;
            }
            accumulator&=(1L<<count)-1;
        }
        byte[] finish() { if(count>0) put((1<<(8-count))-1,8-count); return Arrays.copyOf(out,size); }
    }
}

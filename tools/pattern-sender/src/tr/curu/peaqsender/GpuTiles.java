package tr.curu.peaqsender;

import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.opengl.GLES30;
import android.opengl.GLES31;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * 0.54: TileEncoder backend running assets/tile_encode.comp (GLES 3.1 compute), verified byte-identical to the Java
 * encoder on Mesa llvmpipe (tools/gpu/verify_tile_encode.py) and, per session, against the CPU on the first frame.
 * The EGL context is made current for each call and released after, so any thread may call encode (not concurrently).
 */
final class GpuTiles implements TileEncoder.Backend {
    private static final int SSBO=GLES31.GL_SHADER_STORAGE_BUFFER;
    private final int width,height,tiles;
    private final EGLDisplay display; private final EGLContext context; private final EGLSurface surface;
    private final int program,forceLocation; private final int[] buffers=new int[10];
    // 0.73: two slots of per-frame buffers so frame N can be submitted while frame N-1 is still in flight.
    // Bindings 0 pixels, 3 scans, 4 sizes, 5 controls come from the slot; 1 prev and 2 tables are shared.
    private static final int[][] SLOT={{0,3,4,5},{6,7,8,9}};
    private int nextSlot, pixelsSlot=-1; // pixelsSlot: slot whose pixel buffer holds the last collected frame (0.78)
    private final java.util.ArrayDeque<Integer> inFlight=new java.util.ArrayDeque<>();
    private boolean closed;
    /** Cumulative nanoseconds: upload submit, dispatch until sizes are readable, scan readback (measurement, 0.55). */
    final long[] nanos=new long[3];

    // 0.72 profiling ('gpuprofile' pref): every PROFILE_EVERY calls, time the three shader variants on the current frame
    // with GL_TIME_ELAPSED_EXT queries. Result in profileLine (colour / +DCT+quant / full, ms for all tiles).
    private static final int TIME_ELAPSED=0x88BF, PROFILE_EVERY=300;
    private int[] profilePrograms; private int profileCalls; volatile String profileLine;
    GpuTiles(String source,int[] tables,int width,int height,boolean profile) throws IOException {
        this(source,tables,width,height);
        if(!profile) return;
        current();
        try {
            String extensions=GLES20.glGetString(GLES20.GL_EXTENSIONS);
            if(extensions==null || !extensions.contains("GL_EXT_disjoint_timer_query")){profileLine="GPU profili yok (zaman sorgusu desteklenmiyor)";return;}
            profilePrograms=new int[3];
            for(int k=1;k<=3;k++) profilePrograms[k-1]=compile(source.replaceFirst("#version 310 es\n","#version 310 es\n#define PROFILE "+k+"\n"));
            int[] junk=new int[1];GLES20.glGenBuffers(1,junk,0);
            GLES20.glBindBuffer(SSBO,junk[0]);GLES20.glBufferData(SSBO,tiles*4,null,GLES20.GL_DYNAMIC_DRAW);GLES30.glBindBufferBase(SSBO,6,junk[0]);
            check("profil kurulumu");
        } finally {release();}
    }
    private int compile(String text) throws IOException {
        int shader=GLES20.glCreateShader(GLES31.GL_COMPUTE_SHADER);
        GLES20.glShaderSource(shader,text);GLES20.glCompileShader(shader);
        int[] ok=new int[1];GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,ok,0);
        if(ok[0]==0) throw new IOException("Shader derlenemedi: "+GLES20.glGetShaderInfoLog(shader));
        int p=GLES20.glCreateProgram();GLES20.glAttachShader(p,shader);GLES20.glLinkProgram(p);
        GLES20.glGetProgramiv(p,GLES20.GL_LINK_STATUS,ok,0);
        if(ok[0]==0) throw new IOException("Shader bağlanamadı: "+GLES20.glGetProgramInfoLog(p));
        GLES20.glUseProgram(p);GLES20.glUniform1i(GLES20.glGetUniformLocation(p,"width"),width);
        return p;
    }
    /** Runs the three variants on the uploaded frame; must be called with the context current, before the real pass. */
    private void profile() {
        int[] q=new int[3];GLES30.glGenQueries(3,q,0);
        for(int k=0;k<3;k++) {
            GLES20.glUseProgram(profilePrograms[k]);
            GLES30.glBeginQuery(TIME_ELAPSED,q[k]);GLES31.glDispatchCompute(tiles,1,1);GLES30.glEndQuery(TIME_ELAPSED);
            GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT);
        }
        long[] ms=new long[3];int[] v=new int[1];
        for(int k=0;k<3;k++){GLES30.glGetQueryObjectuiv(q[k],GLES30.GL_QUERY_RESULT,v,0);ms[k]=v[0]&0xffffffffL;}
        GLES30.glDeleteQueries(3,q,0);
        profileLine=String.format(java.util.Locale.ROOT,"GPU profili (8100 karo): renk %.1f, +DCT/nicemleme %.1f, tam %.1f ms",ms[0]/1e6,ms[1]/1e6,ms[2]/1e6);
    }

    GpuTiles(String source,int[] tables,int width,int height) throws IOException {
        this.width=width;this.height=height;tiles=(width/32)*(height/8);
        display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] version=new int[2];
        if(display==EGL14.EGL_NO_DISPLAY || !EGL14.eglInitialize(display,version,0,version,1)) throw new IOException("EGL başlatılamadı");
        EGLConfig[] configs=new EGLConfig[1]; int[] count=new int[1];
        int[] attributes={EGL14.EGL_RENDERABLE_TYPE,0x40 /* EGL_OPENGL_ES3_BIT */,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,EGL14.EGL_NONE};
        if(!EGL14.eglChooseConfig(display,attributes,0,configs,0,1,count,0) || count[0]==0) throw new IOException("EGL yapılandırması yok");
        context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE},0);
        surface=EGL14.eglCreatePbufferSurface(display,configs[0],new int[]{EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE},0);
        if(context==EGL14.EGL_NO_CONTEXT || surface==EGL14.EGL_NO_SURFACE) throw new IOException("EGL bağlamı oluşturulamadı");
        current();
        try {
            int shader=GLES20.glCreateShader(GLES31.GL_COMPUTE_SHADER);
            GLES20.glShaderSource(shader,source);GLES20.glCompileShader(shader);
            int[] ok=new int[1];GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,ok,0);
            if(ok[0]==0) throw new IOException("Shader derlenemedi: "+GLES20.glGetShaderInfoLog(shader));
            program=GLES20.glCreateProgram();GLES20.glAttachShader(program,shader);GLES20.glLinkProgram(program);
            GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);
            if(ok[0]==0) throw new IOException("Shader bağlanamadı: "+GLES20.glGetProgramInfoLog(program));
            GLES20.glUseProgram(program);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"width"),width);
            forceLocation=GLES20.glGetUniformLocation(program,"force");
            GLES20.glGenBuffers(10,buffers,0);
            allocate(1,1,width*height*4,null);allocate(2,2,tables.length*4,IntBuffer.wrap(tables));
            for(int[] s:SLOT){allocate(s[0],0,width*height*4,null);allocate(s[1],3,tiles*768,null);allocate(s[2],4,tiles*4,null);allocate(s[3],5,tiles*4,null);}
            check("kurulum");
        } finally {release();}
    }
    private void allocate(int index,int binding,int bytes,java.nio.Buffer data) {
        GLES20.glBindBuffer(SSBO,buffers[index]);
        GLES20.glBufferData(SSBO,bytes,data,GLES20.GL_DYNAMIC_DRAW);
        GLES30.glBindBufferBase(SSBO,binding,buffers[index]);
    }
    private void current() throws IOException {
        if(!EGL14.eglMakeCurrent(display,surface,surface,context)) throw new IOException("EGL bağlamı etkinleştirilemedi");
    }
    private void release(){EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);}
    private static void check(String where) throws IOException {
        int error=GLES20.glGetError();
        if(error!=GLES20.GL_NO_ERROR) throw new IOException("GL hatası "+where+": 0x"+Integer.toHexString(error));
    }

    @Override public synchronized void encode(int[] rgb,boolean force,int[] coarse,int[] sizes,byte[][] scans) throws IOException {
        submit(rgb,force,coarse); collect(sizes,scans,coarse);
    }
    @Override public boolean picksTables(){return true;}
    @Override public void collect(int[] sizes,byte[][] scans) throws IOException {collect(sizes,scans,null);}
    @Override public boolean pipelined(){return true;}
    // 0.79 zero copy: the panel's VirtualDisplay draws into a SurfaceTexture attached here; submit(null, ...) latches the
    // newest frame and a small compute pass copies the external texture into the slot's pixel buffer (texelFetch:
    // buffer memory order, no transform; 2048/2048 pixels exact in the 2026-11-29 device probe). No CPU pixels.
    private android.graphics.SurfaceTexture texture; private java.util.concurrent.atomic.AtomicLong produced;
    private long latched; private int textureName, copyProgram;
    private static final String COPY_SHADER="#version 310 es\n#extension GL_OES_EGL_image_external_essl3 : require\n"
        +"layout(local_size_x=64) in;\nuniform highp samplerExternalOES frame; uniform int width;\n"
        +"layout(std430,binding=0) writeonly buffer Pixels{uint pix[];};\n"
        +"void main(){int i=int(gl_GlobalInvocationID.x); if(i>=pix.length()) return;\n"
        +" uvec4 c=uvec4(round(texelFetch(frame,ivec2(i%width,i/width),0)*255.0));\n"
        +" pix[i]=c.r|(c.g<<8u)|(c.b<<16u)|(c.a<<24u);}\n";
    /** Attaches the panel's SurfaceTexture (created detached by the service); {@code frames} counts frames it produced. */
    synchronized void attach(android.graphics.SurfaceTexture source,java.util.concurrent.atomic.AtomicLong frames) throws IOException {
        current();
        try {
            int[] name=new int[1]; GLES20.glGenTextures(1,name,0); textureName=name[0];
            GLES20.glBindTexture(android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES,textureName);
            GLES20.glTexParameteri(android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_NEAREST);
            GLES20.glTexParameteri(android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_NEAREST);
            source.attachToGLContext(textureName);
            int shader=GLES20.glCreateShader(GLES31.GL_COMPUTE_SHADER);
            GLES20.glShaderSource(shader,COPY_SHADER);GLES20.glCompileShader(shader);
            int[] ok=new int[1];GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,ok,0);
            if(ok[0]==0) throw new IOException("Kopya shader derlenemedi: "+GLES20.glGetShaderInfoLog(shader));
            copyProgram=GLES20.glCreateProgram();GLES20.glAttachShader(copyProgram,shader);GLES20.glLinkProgram(copyProgram);
            GLES20.glGetProgramiv(copyProgram,GLES20.GL_LINK_STATUS,ok,0);
            if(ok[0]==0) throw new IOException("Kopya shader bağlanamadı: "+GLES20.glGetProgramInfoLog(copyProgram));
            GLES20.glUseProgram(copyProgram);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(copyProgram,"frame"),0);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(copyProgram,"width"),width);
            check("doku bağlama");
            texture=source; produced=frames;
        } finally {release();}
    }
    /** Latches the newest produced frame (drains queued ones) and copies it into the bound pixel buffer. Context current. */
    private void latchTexture(int pixelBuffer) throws IOException {
        long now=produced.get(); int drain=(int)Math.max(1,Math.min(4,now-latched)); // each updateTexImage takes the next queued frame
        for(int i=0;i<drain;i++) texture.updateTexImage();
        latched=now;
        GLES20.glUseProgram(copyProgram);
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES,textureName);
        GLES30.glBindBufferBase(SSBO,0,buffers[pixelBuffer]);
        GLES31.glDispatchCompute((width*height+63)/64,1,1);
        GLES31.glMemoryBarrier(GLES31.GL_SHADER_STORAGE_BARRIER_BIT);
    }
    /** Copy of the last collected frame's pixels (self-test of the zero-copy path, once per session). */
    synchronized void readFrame(int[] into) throws IOException {
        if(pixelsSlot<0 || into.length!=width*height) throw new IOException("GPU karesi okunamaz");
        current();
        try {
            GLES20.glBindBuffer(SSBO,buffers[SLOT[pixelsSlot][0]]);
            ByteBuffer map=(ByteBuffer)GLES30.glMapBufferRange(SSBO,0,width*height*4,GLES30.GL_MAP_READ_BIT);
            if(map==null) {check("kare okuma");throw new IOException("GPU karesi okunamadı");}
            map.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(into);
            GLES30.glUnmapBuffer(SSBO);
        } finally {release();}
    }
    /** Uploads the frame (or, with {@code rgb == null}, latches the attached texture) and dispatches without waiting. */
    @Override public synchronized void submit(int[] rgb,boolean force,int[] coarse) throws IOException {
        if(closed) throw new IOException("GPU kodlayıcı kapalı");
        if(rgb==null && texture==null) throw new IOException("GPU için piksel kaynağı yok");
        if((rgb!=null && rgb.length!=width*height) || coarse.length!=tiles) throw new IOException("GPU geometri uyuşmuyor");
        if(inFlight.size()>=2) throw new IOException("GPU hattında iki kare zaten bekliyor");
        int slot=nextSlot; nextSlot^=1; int[] s=SLOT[slot];
        current();
        try {
            long t0=System.nanoTime();
            GLES20.glUseProgram(program);
            GLES30.glBindBufferBase(SSBO,0,buffers[s[0]]);GLES30.glBindBufferBase(SSBO,3,buffers[s[1]]);
            GLES30.glBindBufferBase(SSBO,4,buffers[s[2]]);GLES30.glBindBufferBase(SSBO,5,buffers[s[3]]);
            if(rgb!=null) {
                GLES20.glBindBuffer(SSBO,buffers[s[0]]);
                GLES20.glBufferSubData(SSBO,0,rgb.length*4,IntBuffer.wrap(rgb));
            } else {latchTexture(s[0]); GLES20.glUseProgram(program); GLES30.glBindBufferBase(SSBO,0,buffers[s[0]]);}
            GLES20.glBindBuffer(SSBO,buffers[s[3]]);
            GLES20.glBufferSubData(SSBO,0,tiles*4,IntBuffer.wrap(coarse));
            nanos[0]+=System.nanoTime()-t0;
            if(profilePrograms!=null && ++profileCalls%PROFILE_EVERY==0) profile();
            GLES20.glUseProgram(program);
            GLES20.glUniform1i(forceLocation,force?1:0);
            GLES31.glDispatchCompute((tiles+63)/64,1,1);
            GLES31.glMemoryBarrier(GLES31.GL_BUFFER_UPDATE_BARRIER_BIT|GLES31.GL_SHADER_STORAGE_BARRIER_BIT);
            GLES20.glFlush(); // start the work now; collect() waits for it later
            check("gönderme");
            inFlight.add(slot);
        } finally {release();}
    }
    /** Waits for the oldest submitted frame and reads its sizes and scans. */
    @Override public synchronized void collect(int[] sizes,byte[][] scans,int[] ctl) throws IOException {
        if(inFlight.isEmpty()) throw new IOException("GPU hattında bekleyen kare yok");
        if(sizes.length!=tiles) throw new IOException("GPU geometri uyuşmuyor");
        int polled=inFlight.poll(); int[] s=SLOT[polled]; pixelsSlot=polled;
        current();
        try {
            long t1=System.nanoTime();
            GLES20.glBindBuffer(SSBO,buffers[s[2]]);
            ByteBuffer sizeMap=(ByteBuffer)GLES30.glMapBufferRange(SSBO,0,tiles*4,GLES30.GL_MAP_READ_BIT);
            if(sizeMap==null) {check("boyut okuma");throw new IOException("GPU boyutları okunamadı");}
            sizeMap.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(sizes);
            GLES30.glUnmapBuffer(SSBO);
            if(ctl!=null) { // 0.77: controls with the tables the shader picked
                GLES20.glBindBuffer(SSBO,buffers[s[3]]);
                ByteBuffer ctlMap=(ByteBuffer)GLES30.glMapBufferRange(SSBO,0,tiles*4,GLES30.GL_MAP_READ_BIT);
                if(ctlMap==null) {check("denetim okuma");throw new IOException("GPU denetimleri okunamadı");}
                ctlMap.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(ctl);
                GLES30.glUnmapBuffer(SSBO);
            }
            long t2=System.nanoTime(); nanos[1]+=t2-t1;
            GLES20.glBindBuffer(SSBO,buffers[s[1]]);
            ByteBuffer scanMap=(ByteBuffer)GLES30.glMapBufferRange(SSBO,0,tiles*768,GLES30.GL_MAP_READ_BIT);
            if(scanMap==null) {check("tarama okuma");throw new IOException("GPU taramaları okunamadı");}
            for(int t=0;t<tiles;t++) {
                int n=sizes[t];
                if(n<0) continue;
                if(n>768) throw new IOException("GPU karo boyutu geçersiz: "+n);
                byte[] scan=new byte[n]; scanMap.position(t*768); scanMap.get(scan); scans[t]=scan;
            }
            GLES30.glUnmapBuffer(SSBO);
            nanos[2]+=System.nanoTime()-t2;
            check("kodlama");
        } finally {release();}
    }

    @Override public boolean pixelsOnBackend(){return true;}
    /** One 32x8 tile of the last collected frame (0.78: overflow and first-scan tiles, CPU-encoded). */
    @Override public synchronized void readTile(int tile,int[] into) throws IOException {
        if(pixelsSlot<0 || tile<0 || tile>=tiles || into.length<256) throw new IOException("GPU karo okunamaz");
        int columns=width/32, origin=(tile/columns)*8*width+(tile%columns)*32;
        current();
        try {
            GLES20.glBindBuffer(SSBO,buffers[SLOT[pixelsSlot][0]]);
            ByteBuffer map=(ByteBuffer)GLES30.glMapBufferRange(SSBO,origin*4,(7*width+32)*4,GLES30.GL_MAP_READ_BIT);
            if(map==null) {check("karo okuma");throw new IOException("GPU karo pikselleri okunamadı");}
            IntBuffer words=map.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            for(int row=0;row<8;row++){words.position(row*width);words.get(into,row*32,32);}
            GLES30.glUnmapBuffer(SSBO);
        } finally {release();}
    }
    /** Re-runs the encoder on the last collected frame with new controls (calm upgrades, 0.78); pipeline must be empty. */
    @Override public synchronized void reencode(int[] ctl,int[] sizes,byte[][] scans) throws IOException {
        if(closed) throw new IOException("GPU kodlayıcı kapalı");
        if(!inFlight.isEmpty() || pixelsSlot<0 || ctl.length!=tiles) throw new IOException("GPU yeniden kodlama yapılamaz");
        int[] s=SLOT[pixelsSlot];
        current();
        try {
            GLES20.glUseProgram(program);
            GLES30.glBindBufferBase(SSBO,0,buffers[s[0]]);GLES30.glBindBufferBase(SSBO,3,buffers[s[1]]);
            GLES30.glBindBufferBase(SSBO,4,buffers[s[2]]);GLES30.glBindBufferBase(SSBO,5,buffers[s[3]]);
            GLES20.glBindBuffer(SSBO,buffers[s[3]]);
            GLES20.glBufferSubData(SSBO,0,tiles*4,IntBuffer.wrap(ctl));
            GLES20.glUniform1i(forceLocation,0);
            GLES31.glDispatchCompute((tiles+63)/64,1,1);
            GLES31.glMemoryBarrier(GLES31.GL_BUFFER_UPDATE_BARRIER_BIT|GLES31.GL_SHADER_STORAGE_BARRIER_BIT);
            check("yeniden kodlama");
        } finally {release();}
        inFlight.add(pixelsSlot);
        collect(sizes,scans,ctl);
    }

    synchronized void close() {
        if(closed)return; closed=true;
        try {
            current();
            if(texture!=null){try{texture.detachFromGLContext();}catch(Exception ignored){} GLES20.glDeleteTextures(1,new int[]{textureName},0);GLES20.glDeleteProgram(copyProgram);texture=null;}
            GLES20.glDeleteBuffers(10,buffers,0);GLES20.glDeleteProgram(program);
        } catch(Exception ignored){}
        release();EGL14.eglDestroySurface(display,surface);EGL14.eglDestroyContext(display,context);
    }
}

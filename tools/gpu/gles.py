"""Masaüstünde (Mesa llvmpipe, EGL surfaceless) GLES 3.1 compute: shader doğrulaması için en küçük ctypes köprüsü."""
import ctypes as C
egl=C.CDLL("libEGL.so.1"); gl=C.CDLL("libGLESv2.so.2")
EGL_PLATFORM_SURFACELESS_MESA=0x31DD
egl.eglGetPlatformDisplay.restype=C.c_void_p; egl.eglGetPlatformDisplay.argtypes=[C.c_uint,C.c_void_p,C.c_void_p]
egl.eglCreateContext.restype=C.c_void_p; egl.eglCreateContext.argtypes=[C.c_void_p,C.c_void_p,C.c_void_p,C.POINTER(C.c_int)]
egl.eglMakeCurrent.argtypes=[C.c_void_p,C.c_void_p,C.c_void_p,C.c_void_p]
egl.eglChooseConfig.argtypes=[C.c_void_p,C.POINTER(C.c_int),C.POINTER(C.c_void_p),C.c_int,C.POINTER(C.c_int)]
egl.eglInitialize.argtypes=[C.c_void_p,C.c_void_p,C.c_void_p]
def init():
    d=egl.eglGetPlatformDisplay(EGL_PLATFORM_SURFACELESS_MESA,None,None)
    assert d and egl.eglInitialize(d,None,None), "EGL"
    egl.eglBindAPI(0x30A0) # EGL_OPENGL_ES_API
    cfg=C.c_void_p(); n=C.c_int()
    attrs=(C.c_int*5)(0x3040,0x0040,0x3033,0,0x3038) # RENDERABLE_TYPE=ES3, SURFACE_TYPE=0
    egl.eglChooseConfig(d,attrs,C.byref(cfg),1,C.byref(n))
    ctx=egl.eglCreateContext(d,cfg if n.value else None,None,(C.c_int*5)(0x3098,3,0x30FB,1,0x3038)) # ES 3.1
    assert ctx, "context"
    assert egl.eglMakeCurrent(d,None,None,ctx), "current"
    gl.glGetString.restype=C.c_char_p
    return gl.glGetString(0x1F02).decode(), gl.glGetString(0x1F01).decode()
if __name__=="__main__": print(init())

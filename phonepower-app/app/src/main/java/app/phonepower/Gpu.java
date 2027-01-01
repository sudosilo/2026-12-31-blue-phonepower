package app.phonepower;

import android.opengl.*;
import java.nio.*;

/** The graphics chip test, the same shader the web page runs. */
final class Gpu {
    double speed;
    String name = "";

    private static final String FRAG =
        "#version 300 es\n" +
        "precision highp float; precision highp int; precision highp usampler2D;\n" +
        "uniform uint base, rounds; out uvec4 color;\n" +
        "const uint K[64]=uint[64](@K@);\n" +
        "uint rr(uint x,int n){return (x>>n)|(x<<(32-n));}\n" +
        "void main(){\n" +
        "  uint n0=base+uint(gl_FragCoord.y)*256u+uint(gl_FragCoord.x),acc=0u;\n" +
        "  for(uint j=0u;j<rounds;j++){\n" +
        "    uint w[16];w[0]=n0+j*65536u;w[1]=0x80000000u;for(int i=2;i<15;i++)w[i]=0u;w[15]=32u;\n" +
        "    uint a=0x6a09e667u,b=0xbb67ae85u,c=0x3c6ef372u,d=0xa54ff53au,e=0x510e527fu,f=0x9b05688cu,g=0x1f83d9abu,h=0x5be0cd19u;\n" +
        "    for(int i=0;i<64;i++){\n" +
        "      int k=i&15;\n" +
        "      if(i>15){uint x=w[(i+1)&15],y=w[(i+14)&15];w[k]+=(rr(x,7)^rr(x,18)^(x>>3))+w[(i+9)&15]+(rr(y,17)^rr(y,19)^(y>>10));}\n" +
        "      uint t=h+(rr(e,6)^rr(e,11)^rr(e,25))+((e&f)^(~e&g))+K[i]+w[k],u=(rr(a,2)^rr(a,13)^rr(a,22))+((a&b)^(a&c)^(b&c));\n" +
        "      h=g;g=f;f=e;e=d+t;d=c;c=b;b=a;a=t+u;\n" +
        "    }\n" +
        "    acc^=a+0x6a09e667u;\n" +
        "  }\n" +
        "  color=uvec4(acc,0u,0u,1u);\n" +
        "}\n";
    private static final String VERT = "#version 300 es\nvoid main(){vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);gl_Position=vec4(p*2.-1.,0.,1.);}";

    private int ub, ur;
    private final IntBuffer px = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asIntBuffer();

    private static int shader(int type, String src) {
        int s = GLES30.glCreateShader(type);
        GLES30.glShaderSource(s, src); GLES30.glCompileShader(s);
        return s;
    }
    private double draw(int base, int rounds, int x, int y) {
        long t = System.nanoTime();
        GLES30.glUniform1ui(ub, base); GLES30.glUniform1ui(ur, rounds);
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3);
        px.position(0);
        GLES30.glReadPixels(x, y, 1, 1, GLES30.GL_RGBA_INTEGER, GLES30.GL_UNSIGNED_INT, px);
        return (System.nanoTime() - t) / 1e6;
    }

    static Gpu measure() {
        Gpu g = new Gpu();
        EGLDisplay d = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
        int[] v = new int[2];
        if (!EGL14.eglInitialize(d, v, 0, v, 1)) { g.name = "no graphics access"; return g; }
        EGLContext c = EGL14.EGL_NO_CONTEXT; EGLSurface s = EGL14.EGL_NO_SURFACE;
        try {
            EGLConfig[] cf = new EGLConfig[1]; int[] n = new int[1];
            EGL14.eglChooseConfig(d, new int[] { EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_NONE }, 0, cf, 0, 1, n, 0);
            if (n[0] > 0) c = EGL14.eglCreateContext(d, cf[0], EGL14.EGL_NO_CONTEXT, new int[] { EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE }, 0);
            if (n[0] < 1 || c == null || c == EGL14.EGL_NO_CONTEXT) { g.name = "too old for the test"; return g; }
            s = EGL14.eglCreatePbufferSurface(d, cf[0], new int[] { EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE }, 0);
            if (!EGL14.eglMakeCurrent(d, s, s, c)) { g.name = "no graphics access"; return g; }
            g.run();
        } finally {
            EGL14.eglMakeCurrent(d, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
            if (s != null && s != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(d, s);
            if (c != null && c != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(d, c);
            EGL14.eglReleaseThread();
        }
        return g;
    }

    private void run() {
        name = String.valueOf(GLES30.glGetString(GLES30.GL_RENDERER));
        StringBuilder k = new StringBuilder();
        for (int i = 0; i < 64; i++) k.append(i > 0 ? "," : "").append(Hasher.K[i] & 0xffffffffL).append('u');
        int p = GLES30.glCreateProgram();
        GLES30.glAttachShader(p, shader(GLES30.GL_VERTEX_SHADER, VERT));
        GLES30.glAttachShader(p, shader(GLES30.GL_FRAGMENT_SHADER, FRAG.replace("@K@", k)));
        GLES30.glLinkProgram(p);
        int[] ok = new int[1];
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, ok, 0);
        if (ok[0] == 0) return;
        GLES30.glUseProgram(p);
        int[] id = new int[1];
        GLES30.glGenVertexArrays(1, id, 0); GLES30.glBindVertexArray(id[0]);
        GLES30.glGenTextures(1, id, 0); GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id[0]);
        GLES30.glTexStorage2D(GLES30.GL_TEXTURE_2D, 1, GLES30.GL_RGBA32UI, 256, 256);
        int tex = id[0];
        GLES30.glGenFramebuffers(1, id, 0); GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, id[0]);
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0, GLES30.GL_TEXTURE_2D, tex, 0);
        GLES30.glViewport(0, 0, 256, 256);
        ub = GLES30.glGetUniformLocation(p, "base"); ur = GLES30.glGetUniformLocation(p, "rounds");
        draw(0, 2, 97, 0);
        if (px.get(0) != (Hasher.ofNumber(97) ^ Hasher.ofNumber(97 + 65536))) { name = "wrong answers, not counted"; return; }
        int n = 1; double ms = draw(0, 1, 0, 0);
        while (ms < 20 && n < 4096) { n *= 2; ms = draw(0, n, 0, 0); }
        double done = 0, spent = 0; int b = 0;
        while (spent < 2500) { spent += draw(b, n, 255, 255); done += n * 65536.0; b += n * 65536; }
        if (GLES30.glGetError() == 0) speed = done / spent * 1000;
    }
}

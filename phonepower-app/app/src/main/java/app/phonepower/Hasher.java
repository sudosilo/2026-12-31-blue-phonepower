package app.phonepower;

/** The same SHA-256 loop the web page runs, so app and page speeds can be compared. */
final class Hasher {
    static final int[] K = new int[64], H = new int[8];
    static {
        int n = 0;
        for (int c = 2; n < 64; c++) {
            boolean p = true;
            for (int i = 2; i * i <= c; i++) if (c % i == 0) { p = false; break; }
            if (!p) continue;
            if (n < 8) H[n] = frac(Math.sqrt(c));
            K[n++] = frac(Math.cbrt(c));
        }
    }
    private static int frac(double x) { return (int) (long) ((x - Math.floor(x)) * 4294967296.0); }

    private final int[] w = new int[64];
    final int[] m = new int[16];

    /** Hashes the one block in m and returns the first word of the result. */
    int block() {
        final int[] w = this.w, k = K;
        System.arraycopy(m, 0, w, 0, 16);
        for (int i = 16; i < 64; i++) {
            int x = w[i - 15], y = w[i - 2];
            w[i] = w[i - 16] + ((x >>> 7 | x << 25) ^ (x >>> 18 | x << 14) ^ x >>> 3)
                 + w[i - 7] + ((y >>> 17 | y << 15) ^ (y >>> 19 | y << 13) ^ y >>> 10);
        }
        int a = H[0], b = H[1], c = H[2], d = H[3], e = H[4], f = H[5], g = H[6], h = H[7];
        for (int i = 0; i < 64; i++) {
            int t = h + ((e >>> 6 | e << 26) ^ (e >>> 11 | e << 21) ^ (e >>> 25 | e << 7)) + ((e & f) ^ (~e & g)) + k[i] + w[i];
            int u = ((a >>> 2 | a << 30) ^ (a >>> 13 | a << 19) ^ (a >>> 22 | a << 10)) + ((a & b) ^ (a & c) ^ (b & c));
            h = g; g = f; f = e; e = d + t; d = c; c = b; b = a; a = t + u;
        }
        return a + H[0];
    }

    /** First word of the hash of one four byte number, which is what the graphics test computes. */
    static int ofNumber(int n) {
        Hasher s = new Hasher();
        s.m[0] = n; s.m[1] = 0x80000000; s.m[15] = 32;
        return s.block();
    }

    static volatile int sink;

    /** Hashes per second with one thread per core. */
    static double measure(int threads, final long ms) throws InterruptedException {
        final double[] got = new double[threads];
        Thread[] ts = new Thread[threads];
        for (int i = 0; i < threads; i++) {
            final int id = i;
            ts[i] = new Thread(new Runnable() { public void run() {
                Hasher s = new Hasher();
                s.m[1] = 0x80000000; s.m[15] = 32;
                spin(s, 500);
                got[id] = spin(s, ms);
            } });
            ts[i].start();
        }
        double sum = 0;
        for (int i = 0; i < threads; i++) { ts[i].join(); sum += got[i]; }
        return sum;
    }
    private static double spin(Hasher s, long ms) {
        long start = System.nanoTime(), now; long c = 0; int x = 0;
        do {
            for (int i = 0; i < 500; i++) { s.m[0]++; x ^= s.block(); }
            c += 500; now = System.nanoTime() - start;
        } while (now < ms * 1000000L);
        sink ^= x;
        return c * 1e9 / now;
    }
}

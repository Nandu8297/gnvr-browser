package app.gnvr.browser;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Arrays;

/**
 * The list of advertising, tracking and malware hosts.
 * Each host is stored as one 64-bit number in a sorted list, so a lookup needs about 17 steps.
 * That is small and fast compared with keeping 85,000 pieces of text in memory.
 */
final class Blocklist {
    private static final int MAGIC = 0x5A424C31;             // the letters "ZBL1", marks our file type
    private final long[] hashes;                             // sorted numbers, one for each host

    private Blocklist(long[] hashes) { this.hashes = hashes; }

    /** An empty list, used if the file cannot be read. The browser then still works. */
    static Blocklist empty() { return new Blocklist(new long[0]); }

    /** Reads the file made by tools/update_blocklist.py. */
    static Blocklist read(InputStream in) throws IOException {
        DataInputStream data = new DataInputStream(in);
        if (data.readInt() != MAGIC) throw new IOException("not a blocklist file");
        int count = data.readInt();
        if (count < 0 || count > 2000000) throw new IOException("bad blocklist size");
        byte[] raw = new byte[count * 8];                    // 8 bytes for each number
        data.readFully(raw);                                 // fails if the file is cut short
        long[] hashes = new long[count];
        ByteBuffer.wrap(raw).asLongBuffer().get(hashes);     // turn bytes into numbers in one go
        return new Blocklist(hashes);
    }

    int size() { return hashes.length; }

    /** True when the host, or a parent of it, is on the list: "x.ads.com" also matches "ads.com". */
    boolean blocks(String host) {
        if (host == null) return false;
        String h = host;
        while (h.indexOf('.') > 0) {                         // stop before testing only "com"
            if (Arrays.binarySearch(hashes, hash(h)) >= 0) return true;
            h = h.substring(h.indexOf('.') + 1);             // drop the first part and try again
        }
        return false;
    }

    /** FNV-1a, a simple and quick way to turn text into a number. The Python tool uses the same one. */
    static long hash(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i) & 0xff;
            h *= 0x100000001b3L;
        }
        return h;
    }
}

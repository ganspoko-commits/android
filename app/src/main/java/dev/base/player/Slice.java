package dev.base.player;

import java.io.*;

/** Shared by the editor and exported WebView. A bounded stream avoids loading the prefix. */
public final class Slice extends FilterInputStream {
    private long remaining;
    private Slice(InputStream source, long length) { super(source); remaining = length; }

    public static InputStream open(InputStream input, String range) throws IOException {
        if (range == null) return input;
        try {
            String[] parts = range.split(",", -1);
            if (parts.length != 2) throw new IOException("Invalid slice");
            long offset = Long.parseLong(parts[0]), size = Long.parseLong(parts[1]);
            if (offset < 0 || size < 1) throw new IOException("Invalid slice");
            if (input instanceof FileInputStream) {
                ((FileInputStream)input).getChannel().position(offset);
            } else {
                while (offset > 0) {
                    long n = input.skip(offset);
                    if (n <= 0) {
                        if (input.read() < 0) break;
                        n = 1;
                    }
                    offset -= n;
                }
            }
            return new Slice(input,size);
        } catch (IOException | RuntimeException e) {
            input.close();
            throw e;
        }
    }

    @Override public int available() throws IOException { return (int)Math.min(remaining,in.available()); }
    @Override public int read() throws IOException {
        if (remaining == 0) return -1;
        int n = in.read();
        if (n >= 0) remaining--;
        return n;
    }
    @Override public int read(byte[] b) throws IOException { return read(b,0,b.length); }
    @Override public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0) return 0;
        if (remaining == 0) return -1;
        int n = in.read(b,off,(int)Math.min(remaining,len));
        if (n > 0) remaining -= n;
        return n;
    }
    @Override public long skip(long n) throws IOException {
        long skipped = in.skip(Math.min(remaining,Math.max(n,0)));
        remaining -= skipped;
        return skipped;
    }
}

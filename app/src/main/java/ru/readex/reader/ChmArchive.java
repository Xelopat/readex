package ru.readex.reader;

import java.util.List;

final class ChmArchive {
    static { System.loadLibrary("readex_chm"); }
    static native long open(String path);
    static native List<String> entries(long handle);
    static native byte[] read(long handle, String path);
    static native void close(long handle);
}
